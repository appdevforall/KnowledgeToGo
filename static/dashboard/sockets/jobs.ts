// sockets/jobs.ts — ADFA-4838 (Phase 2 of ADFA-4832)
//
// Durable, module-scoped job engine for live content operations. Unlike the Phase 1
// socket handlers (job state lived in the socket closure and was SIGKILLed on
// disconnect), a job here is owned by the dashboard process and persisted to sqlite,
// so it survives a client disconnect AND a dashboard restart. Each content type
// (kiwix/maps/books) registers a Runner; the manager owns the lifecycle, persistence,
// cancellation and boot-time reconciliation. Progress is stored structured (phase +
// percent + bytes/sec), so clients never scrape terminal text.
import Database from 'better-sqlite3';
import { spawn, ChildProcess, SpawnOptions } from 'child_process';
import fs from 'fs';
import path from 'path';
import { RollingLog, LogSlice } from './rolling-log';

export type JobType = 'kiwix' | 'maps' | 'books' | 'kolibri' | 'basemaps' | 'code-assets' | 'code-addons' | 'forgejo' | 'forgejo-bin' | 'phyphox';
export type JobPhase =
    | 'queued' | 'downloading' | 'indexing' | 'processing'
    // ADFA-4894 (control surface): 'paused' is a stopped-but-resumable state — like 'canceled' it
    // halts the runner, but UNLIKE cancel it keeps the partial on disk so resume() continues from it.
    | 'paused'
    | 'done' | 'error' | 'canceled';

/** A persisted job row. `percent` is -1 when indeterminate; `speed` is bytes/sec. */
export interface Job {
    id: string;
    type: JobType;
    target: string;        // JSON-encoded string[] of item ids
    phase: JobPhase;
    percent: number;
    speed: number;
    // K2GO-503: whole-job seconds remaining, or -1 when unknown (indeterminate, idle, or no total).
    eta: number;
    detail: string | null; // free-form current item / message
    error: string | null;
    /** K2GO-475: JSON outcome a runner records on success (e.g. a partial import's counts). */
    result: string | null;
    created: number;
    updated: number;
}

export interface JobUpdate {
    phase?: JobPhase;
    percent?: number;
    speed?: number;
    eta?: number;
    detail?: string | null;
    error?: string | null;
    result?: string | null;
}

/** Passed to a runner: report progress, check cancellation, spawn tracked children. */
export interface RunnerContext {
    readonly job: Job;
    /** Raw request items (strings for kiwix; objects for maps/books). */
    readonly items: unknown[];
    /** Convenience view: just the string items (kiwix ZIM filenames). */
    readonly ids: string[];
    update(patch: JobUpdate): void;
    isCanceled(): boolean;
    throwIfCanceled(): void;
    /** ADFA-4894 (control surface): true when the job was PAUSED (not canceled). A runner uses this
     *  to skip its clean-on-cancel — a paused download keeps its partial so resume() continues it. */
    isPaused(): boolean;
    /** ADFA-4894: aborted when the job is canceled OR paused, so an in-flight fetch (books) can be
     *  interrupted — a child process is killed via SIGKILL, but a fetch has no process. */
    readonly signal: AbortSignal;
    /** Spawn a child that is killed automatically on cancel and untracked on exit. */
    spawn(cmd: string, args: string[], opts?: SpawnOptions): ChildProcess;
    log(line: string): void;
    /** ADFA-4893: report reconnect progress so the poll surfaces "Reconnecting n/total". (0,0) clears it. */
    reportRetry(attempt: number, total: number): void;
    /** K2GO-682: bytes done and the total of a byte download, for the "done of total" line (in memory). */
    reportBytes?(done: number, total: number): void;
}

export type Runner = (ctx: RunnerContext) => Promise<void>;

/** Thrown by throwIfCanceled(); mapped to phase 'canceled' rather than 'error'. */
export class CanceledError extends Error {
    constructor() { super('canceled'); this.name = 'CanceledError'; }
}

/** ADFA-4894: a runner throws this when stopped by pause(); mapped to 'paused' (partial kept). */
export class PausedError extends Error {
    constructor() { super('paused'); this.name = 'PausedError'; }
}

/**
 * ADFA-4894: why a runner is stopping — so every runner handles pause vs cancel the same way (pause
 * keeps the partial; cancel cleans it). Returns null for a real error. Keyed on the job flags, not
 * the error type: a fetch/withRetry only aborts because the job was paused or canceled, so the flags
 * are the source of truth and each runner does just its own cleanup on 'canceled'.
 */
export function classifyStop(ctx: RunnerContext): 'paused' | 'canceled' | null {
    // Cancel first: a Cancel during a pause's flush sets both flags, and it is the last decision.
    if (ctx.isCanceled()) return 'canceled';
    if (ctx.isPaused()) return 'paused';
    return null;
}

/** Throws the error that matches why the job is stopping, if it is. */
export function throwIfStopped(ctx: RunnerContext): void {
    const stop = classifyStop(ctx);
    if (stop === 'paused') throw new PausedError();
    if (stop === 'canceled') throw new CanceledError();
}

const DB_PATH = process.env.K2GO_JOBS_DB || '/library/dashboard/jobs.db';
const ACTIVE: JobPhase[] = ['queued', 'downloading', 'indexing', 'processing'];
// K2GO-317: time a paused child gets to flush its resume checkpoint on SIGTERM before killAll
// SIGKILLs a survivor that ignored it. The flush is not bounded: go-pmtiles fsyncs the output (up to
// the periodic-checkpoint interval of unsynced data) before it writes the journal, so a fast link onto
// slow storage can take many seconds. So this is a last-resort cap, not the expected path: the child
// normally exits on its own right after the flush (go-pmtiles ends with phase:paused, exit_code:3) and
// the exit handler resolves before this fires. The job is already shown 'paused' the moment we SIGTERM
// (patch below), so a long cap has no user-visible cost. A SIGKILL during the save does not corrupt: the
// journal is replaced atomically and lists only on-disk data.
const PAUSE_GRACE_MS = 60_000;

class JobManager {
    private db: Database.Database;
    private runners = new Map<JobType, Runner>();
    private discards = new Map<JobType, (job: Job) => void>();
    private runtime = new Map<string, { canceled: boolean; paused: boolean; procs: Set<ChildProcess>; ac: AbortController; retryAttempt: number; retryTotal: number; bytesDone: number; bytesTotal: number }>();
    // ADFA-4879: bounded rolling log tail per job for the live-log REST endpoint.
    private readonly logTail = new RollingLog();

    constructor() {
        try { fs.mkdirSync(path.dirname(DB_PATH), { recursive: true }); } catch { /* best effort */ }
        this.db = new Database(DB_PATH);
        this.db.pragma('journal_mode = WAL');
        this.db.exec(`CREATE TABLE IF NOT EXISTS jobs (
            id TEXT PRIMARY KEY,
            type TEXT NOT NULL,
            target TEXT NOT NULL,
            phase TEXT NOT NULL,
            percent INTEGER NOT NULL DEFAULT -1,
            speed INTEGER NOT NULL DEFAULT 0,
            eta INTEGER NOT NULL DEFAULT -1,
            detail TEXT,
            error TEXT,
            created INTEGER NOT NULL,
            updated INTEGER NOT NULL
        );`);
        // K2GO-475: added after the first release; older databases get the column here.
        const cols = this.db.prepare(`PRAGMA table_info(jobs)`).all() as Array<{ name: string }>;
        if (!cols.some((c) => c.name === 'result')) this.db.exec(`ALTER TABLE jobs ADD COLUMN result TEXT`);
        // K2GO-503: older databases predate the eta column.
        if (!cols.some((c) => c.name === 'eta')) this.db.exec(`ALTER TABLE jobs ADD COLUMN eta INTEGER NOT NULL DEFAULT -1`);
    }

    registerRunner(type: JobType, runner: Runner): void {
        this.runners.set(type, runner);
    }

    /** Cleanup for a Cancel of a PAUSED job of this type: its runner already exited and kept its
     *  partial for Resume, so only this removes it. Optional per type; fire-and-forget. */
    registerDiscard(type: JobType, discard: (job: Job) => void): void {
        this.discards.set(type, discard);
    }

    /** Create + start a job. Returns the persisted row immediately (phase 'queued').
     *  `items` are strings for kiwix (ZIM filenames) or objects for maps/books. */
    create(type: JobType, items: unknown[]): Job {
        const now = Date.now();
        const id = `${type}-${now}-${Math.random().toString(36).slice(2, 8)}`;
        const job: Job = {
            id, type, target: JSON.stringify(items), phase: 'queued',
            percent: -1, speed: 0, eta: -1, detail: null, error: null, result: null, created: now, updated: now,
        };
        this.db.prepare(
            `INSERT INTO jobs (id,type,target,phase,percent,speed,eta,detail,error,result,created,updated)
             VALUES (@id,@type,@target,@phase,@percent,@speed,@eta,@detail,@error,@result,@created,@updated)`
        ).run(job);
        this.launch(job);
        return job;
    }

    get(id: string): Job | undefined {
        return this.db.prepare(`SELECT * FROM jobs WHERE id = ?`).get(id) as Job | undefined;
    }

    list(type?: JobType): Job[] {
        return (type
            ? this.db.prepare(`SELECT * FROM jobs WHERE type = ? ORDER BY created DESC`).all(type)
            : this.db.prepare(`SELECT * FROM jobs ORDER BY created DESC`).all()) as Job[];
    }

    /** Read the log tail from an absolute line cursor (`since`), for incremental polling. */
    getLog(id: string, since: number): LogSlice {
        return this.logTail.getSince(id, since);
    }

    /** Cancel a running job (kills its children) and marks it 'canceled'. */
    cancel(id: string): boolean {
        const job = this.get(id);
        if (!job) return false;
        const rt = this.runtime.get(id);
        if (rt) {
            rt.canceled = true;
            this.killAll(rt);
            try { rt.ac.abort(); } catch { /* ADFA-4894: interrupt an in-flight fetch too */ }
        }
        // ADFA-4896: finalize to 'canceled' from any non-terminal phase, INCLUDING 'paused'. A paused
        // job's runner has already exited (no rt to kill), so without this it would linger 'paused'
        // forever after a Cancel-after-Stop. A pause keeps the partial for Resume (K2GO-317), so a
        // type that registered a discard removes it here.
        if (!rt && job.phase === 'paused') {
            try { this.discards.get(job.type)?.(job); } catch (e) { console.log(`[job ${id}] discard failed: ${String(e)}`); }
        }
        if (ACTIVE.includes(job.phase) || job.phase === 'paused') this.patch(id, { phase: 'canceled' });
        return true;
    }

    /**
     * ADFA-4894 (control surface): pause a running job. Stops the runner like cancel, but with
     * SIGTERM not SIGKILL (K2GO-317), so a child like pmtiles can flush a complete resume checkpoint
     * before it exits; it aborts an in-flight fetch, marks it 'paused', and the runner does NOT clean
     * its partial (it checks {@link RunnerContext.isPaused}), so {@link #resume} continues from the
     * checkpoint. Only an ACTIVE job can be paused. Idempotent on a non-active job.
     */
    pause(id: string): boolean {
        const job = this.get(id);
        if (!job) return false;
        if (!ACTIVE.includes(job.phase)) return false;
        const rt = this.runtime.get(id);
        if (rt) {
            rt.paused = true;
            this.killAll(rt, 'SIGTERM');   // graceful: let the child flush its resume checkpoint
            try { rt.ac.abort(); } catch { /* interrupt an in-flight fetch */ }
        }
        this.patch(id, { phase: 'paused' });
        return true;
    }

    /**
     * ADFA-4894: resume a paused job — re-launch the runner, which continues from its on-disk
     * checkpoint (aria2 --continue for kiwix; per-item for books; the pmtiles resume journal for
     * maps). No-op unless the job is 'paused' and nothing is already running for it.
     */
    resume(id: string): boolean {
        const job = this.get(id);
        if (!job || job.phase !== 'paused') return false;
        if (this.runtime.has(id)) return false;   // already running
        // Leave 'paused' for an ACTIVE phase before relaunching, so the completion guard in launch()
        // (which only finalizes an ACTIVE job to 'done') and the UI both see it running at once.
        this.patch(id, { phase: 'queued', result: null });
        this.launch(job);
        return true;
    }

    /**
     * ADFA-4894: retry a job that ended in 'error' — re-launch it. Where the runner is resumable the
     * partial is still on disk (kiwix keeps it on a real error), so this continues rather than
     * restarts. No-op unless the job is in 'error' and nothing is already running for it.
     */
    retry(id: string): boolean {
        const job = this.get(id);
        if (!job || job.phase !== 'error') return false;
        if (this.runtime.has(id)) return false;
        // Move off 'error' to an ACTIVE phase before relaunch (clears the error, satisfies the
        // completion guard, and the UI shows it running immediately).
        this.patch(id, { phase: 'queued', error: null, result: null });
        this.launch(job);
        return true;
    }

    /** ADFA-4893: live reconnect state for the poll (in-memory; 0/0 when not reconnecting). */
    retrySnapshot(id: string): { retryAttempt: number; retryTotal: number } {
        const rt = this.runtime.get(id);
        return { retryAttempt: rt?.retryAttempt ?? 0, retryTotal: rt?.retryTotal ?? 0 };
    }

    /** K2GO-682: bytes done and the total of the running download (in memory; 0/0 when not known). */
    bytesSnapshot(id: string): { bytesDone: number; bytesTotal: number } {
        const rt = this.runtime.get(id);
        return { bytesDone: rt?.bytesDone ?? 0, bytesTotal: rt?.bytesTotal ?? 0 };
    }

    /** Resume jobs that were mid-flight when the dashboard last stopped. */
    reconcileOnBoot(): void {
        const stuck = this.db.prepare(
            `SELECT * FROM jobs WHERE phase IN ('queued','downloading','indexing','processing')`
        ).all() as Job[];
        for (const job of stuck) this.launch(job);
    }

    /**
     * ADFA-4896: stop a job's children. A runner that shells through a wrapper (e.g. maps via
     * `sudo`) spawns detached, so the wrapper is a process-group leader; we signal the whole group
     * (-pid) so the real worker dies with it, not just the wrapper — otherwise the worker is
     * reparented and runs to completion in the background (the region ends up added even though the
     * job was stopped). For a non-detached child (kiwix's aria2c), -pid names a group that doesn't
     * exist and the group signal is a harmless no-op; the direct signal still stops it.
     *
     * K2GO-317: cancel uses SIGKILL (the partial is discarded anyway); pause passes SIGTERM so the
     * child flushes a complete resume checkpoint first (a SIGKILL leaves a truncated journal that
     * cannot resume). A child that ignores SIGTERM is SIGKILLed after a grace, skipped when the child
     * has already exited (p.exitCode/signalCode) so an already-exited process is never re-signaled.
     */
    private killAll(rt: { procs: Set<ChildProcess> }, signal: NodeJS.Signals = 'SIGKILL'): void {
        for (const p of rt.procs) {
            try { if (p.pid) process.kill(-p.pid, signal); } catch { /* no such group / already gone */ }
            try { p.kill(signal); } catch { /* already gone */ }
            if (signal !== 'SIGKILL') {
                // Graceful SIGTERM above let the child flush its resume checkpoint. If it is still
                // running after the grace, SIGKILL the group. p.exitCode/signalCode is Node's own
                // record of whether this child exited, so a finished child is never re-signaled (no
                // reused-PID hit); the group kill is a caught no-op if the group is already gone.
                setTimeout(() => {
                    if (p.exitCode !== null || p.signalCode !== null) return;
                    try { if (p.pid) process.kill(-p.pid, 'SIGKILL'); } catch { /* gone */ }
                    try { p.kill('SIGKILL'); } catch { /* gone */ }
                }, PAUSE_GRACE_MS).unref();
            }
        }
    }

    private patch(id: string, patch: JobUpdate): void {
        const cur = this.get(id);
        if (!cur) return;
        const next: Job = {
            ...cur,
            phase: patch.phase ?? cur.phase,
            percent: patch.percent ?? cur.percent,
            speed: patch.speed ?? cur.speed,
            eta: patch.eta ?? cur.eta,
            detail: patch.detail !== undefined ? patch.detail : cur.detail,
            error: patch.error !== undefined ? patch.error : cur.error,
            result: patch.result !== undefined ? patch.result : cur.result,
            updated: Date.now(),
        };
        this.db.prepare(
            `UPDATE jobs SET phase=@phase,percent=@percent,speed=@speed,eta=@eta,detail=@detail,error=@error,result=@result,updated=@updated WHERE id=@id`
        ).run(next);
    }

    private launch(job: Job): void {
        const runner = this.runners.get(job.type);
        if (!runner) { this.patch(job.id, { phase: 'error', error: `no runner for ${job.type}` }); return; }

        const rt = { canceled: false, paused: false, procs: new Set<ChildProcess>(), ac: new AbortController(), retryAttempt: 0, retryTotal: 0, bytesDone: 0, bytesTotal: 0 };
        this.runtime.set(job.id, rt);

        let items: unknown[] = [];
        try { const parsed = JSON.parse(job.target); items = Array.isArray(parsed) ? parsed : []; } catch { items = []; }
        const ids = items.filter((x): x is string => typeof x === 'string');

        const ctx: RunnerContext = {
            job, items, ids,
            // ADFA-4896: once the job is stopped, drop late updates so a slow-dying process (or a
            // final progress line racing the kill) can't resurrect the paused/canceled phase.
            update: (p) => { if (rt.canceled || rt.paused) return; this.patch(job.id, p); },
            isCanceled: () => rt.canceled,
            throwIfCanceled: () => { if (rt.canceled) throw new CanceledError(); },
            isPaused: () => rt.paused,
            signal: rt.ac.signal,
            reportRetry: (attempt, total) => { rt.retryAttempt = attempt; rt.retryTotal = total; },
            reportBytes: (done, total) => { rt.bytesDone = done; rt.bytesTotal = total; },
            spawn: (cmd, args, opts) => {
                const child = opts ? spawn(cmd, args, opts) : spawn(cmd, args);
                rt.procs.add(child);
                child.on('exit', () => rt.procs.delete(child));
                return child;
            },
            log: (line) => { this.logTail.append(job.id, line); console.log(`[job ${job.id}] ${line}`); },
        };

        Promise.resolve()
            .then(() => runner(ctx))
            .then(() => {
                const cur = this.get(job.id);
                if (cur && ACTIVE.includes(cur.phase)) this.patch(job.id, { phase: 'done', percent: 100, eta: -1 });
            })
            .catch((err: unknown) => {
                if (err instanceof PausedError || rt.paused) {
                    this.patch(job.id, { phase: 'paused' });
                } else if (err instanceof CanceledError || rt.canceled) {
                    this.patch(job.id, { phase: 'canceled' });
                } else {
                    const msg = err instanceof Error ? err.message : String(err);
                    this.patch(job.id, { phase: 'error', error: msg });
                }
            })
            .finally(() => { this.runtime.delete(job.id); });
    }
}

/** Singleton shared by every type's runner and the REST routes. */
export const jobs = new JobManager();
