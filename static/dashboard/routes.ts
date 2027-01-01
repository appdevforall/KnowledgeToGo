// routes.ts — ADFA-4838
//
// REST surface over the durable job engine. Short, stateless calls the app (and the
// web UI) use instead of a long-lived socket: start a job, poll its structured status,
// cancel it. The job itself lives in the dashboard process (see sockets/jobs.ts), so
// none of these calls hold state — a client can drop and re-attach by polling the id.
import express, { Router, Request, Response } from 'express';
import { spawn } from 'child_process';
import fs from 'fs';
import path from 'path';
import { jobs, Job, JobType } from './sockets/jobs';
import { ZIMS_DIR, ZIM_NAME_RE, listPartials, discardPartial, jobFiles } from './sockets/kiwix.partials';
import { searchCatalog, listLibrary, removeBook, listLanguages, getCalibreSession, verifyCalibreCredentials } from './sockets/books.query';
import {
    parseBox, parseEstimateFrom, listFqrRegions, REGION_NAME_RE, estimateArgs, installedHasModernCli, EXIT_CONFLICT,
} from './sockets/maps.socket';
import { deleteRegion } from './sockets/maps.exec';
import {
    preflight, listInstalledChannels, browseRemoteChannels, resolveIdentifier,
    browseChannelTree, buildLocalSubtree, estimateSelection, deleteChannel, getKolibriTask,
    verifyCredentials, ChannelNotInstalledError,
} from './sockets/kolibri.query';
import { checkReadiness, KolibriAuthError, KolibriApiError, login as kolibriLogin } from './sockets/kolibri.session';
import { login as forgejoLogin, ForgejoAuthError } from './sockets/forgejo.session';
import {
    passwordStatus, changePassword, resetPassword, randomizePassword, revealPassword,
    PasswordError, httpStatusFor,
} from './sockets/passwords';
import { forgejoStatus } from './sockets/forgejo.status';
import {
    describeCredential, setCredential, clearCredential, isServiceName,
} from './sockets/credentials';
import { isRestartableService, restartService } from './sockets/services';
import { PRIVACY_SWITCHES, findSwitch, readState, applyOutbound } from './sockets/privacy';
import { getFirehoseState } from './sockets/log-rotate';
import { resolveRebuildState } from './sockets/rebuild-status';
import { conexProxy } from './sockets/conex-proxy';
import { sizeReader } from './sockets/update-size';

// ADFA-4879: FQR helpers reached from the app (in-app region download/delete instead of the
// copy-paste-into-a-terminal flow). tile-extract.py is installed on the box by the upstream maps
// role; the CLI and its contract live in sockets/maps.socket.ts.

// ADFA-5004: Kiwix ZIM management (list + delete), reached from the app so users can free space
// without the retired web dashboard. KIWIX_INDEXER mirrors sockets/kiwix.exec.ts — keep in sync;
// the folders and the name rule come from sockets/kiwix.partials.ts (K2GO-678). ZIM_NAME_RE only ever matches a plain "<file>.zim" (no path separators), so a delete can
// never escape ZIMS_DIR.
const KIWIX_INDEXER = '/usr/bin/iiab-make-kiwix-lib';

const VALID_TYPES: JobType[] = ['kiwix', 'maps', 'books', 'kolibri', 'basemaps', 'code-assets', 'code-addons', 'forgejo', 'forgejo-bin', 'phyphox'];
function isType(t: string): t is JobType {
    return (VALID_TYPES as string[]).includes(t);
}

/** Public shape returned to clients: ids as an array, no raw JSON column. */
function parseResult(raw: string | null): unknown {
    if (!raw) return null;
    try { return JSON.parse(raw); } catch { return null; }
}

function toApi(job: Job) {
    let ids: string[] = [];
    try { ids = JSON.parse(job.target) as string[]; } catch { ids = []; }
    return {
        id: job.id,
        type: job.type,
        ids,
        phase: job.phase,
        percent: job.percent,
        speed: job.speed,
        eta: job.eta,
        detail: job.detail,
        error: job.error,
        result: parseResult(job.result),
        updated: job.updated,
    };
}

export const apiRouter: Router = express.Router();

// --- Content-exchange core (conex-core) relay -------------------------------------------------
// K2GO-427. Forward /v1/* to the in-box conex-core service (127.0.0.1:9500). Reached externally
// at /k2go-api/v1/*. dash-node only relays; the core owns the content state (ADR D1b).
apiRouter.use('/v1', conexProxy);

// --- Books: direct (non-job) queries over the offline catalog + Calibre-Web library ---------
// ADFA-4850. Ported from the socket.io handlers; the download itself stays a durable job
// (POST /books/download). These paths don't collide with the generic /:type/* routes below.

// Search the offline Gutenberg catalog. ?q= (FTS) | ?filter=educational | (default) top-by-downloads.
// ADFA-5329: ?offset= pages through the results for the client's "Load more".
apiRouter.get('/books/search', (req: Request, res: Response): void => {
    try {
        const q = String(req.query.q ?? '');
        const filter = String(req.query.filter ?? '');
        const lang = String(req.query.lang ?? '');
        const offset = parseInt(String(req.query.offset ?? '0'), 10);
        const limit = parseInt(String(req.query.limit ?? '40'), 10);
        res.json(searchCatalog(q, filter, lang, offset, limit));
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'search failed' });
    }
});

// The distinct languages present in the catalog (for the language picker).
apiRouter.get('/books/languages', (_req: Request, res: Response): void => {
    try {
        res.json(listLanguages());
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'languages read failed' });
    }
});

// The local Calibre-Web library (EPUB books) — for "Your books" / Read a Book.
apiRouter.get('/books/library', (_req: Request, res: Response): void => {
    try {
        res.json(listLibrary());
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'library read failed' });
    }
});

// Remove a book from the Calibre-Web library.
apiRouter.post('/books/library/:id/remove', async (req: Request, res: Response): Promise<void> => {
    const id = parseInt(String(req.params.id), 10);
    if (!Number.isFinite(id)) { res.status(400).json({ error: 'bad id' }); return; }
    try {
        await removeBook(id);
        res.json({ ok: true });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'remove failed' });
    }
});

// --- Maps FQR: estimate + delete (ADFA-4879) --------------------------------------------------
// These are direct (non-job) ops. The download itself stays a durable job (POST /maps/download).
// Declared before the generic /:type/* routes so the literal paths win.

// Size estimate for a region, for the in-app consent step: { transfer, archive, free, free_after }
// (bytes). We drive the script's INTERACTIVE `extract`, read the size prompt it prints
// (parseEstimateFrom: stdout or stderr), then it aborts WITHOUT downloading: stdin is at EOF, so its
// confirm input() raises EOFError even if the prompt wording changes. The estimate is printed before
// that input(), so we still capture it. It takes no lock, so it also works while a region downloads.
// Needs connectivity + a moment (pmtiles --dry-run).
const MAPS_ESTIMATE_TIMEOUT_MS = 60000;
apiRouter.post('/maps/estimate', (req: Request, res: Response): void => {
    const parsed = parseBox(String((req.body as { box?: unknown })?.box ?? ''));
    if (!parsed.ok) { res.status(400).json({ error: parsed.error }); return; }
    // A unique throwaway name so we never hit the "overwrite existing?" branch.
    const probeName = 'est_' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
    const p = spawn('sudo', estimateArgs(probeName, parsed.box, installedHasModernCli()),
        { env: { ...process.env, PYTHONUNBUFFERED: '1' }, stdio: ['ignore', 'pipe', 'pipe'] });

    let out = '', err = '', done = false;
    const finish = (fn: () => void) => {
        if (done) return; done = true; clearTimeout(timer);
        try { p.kill('SIGKILL'); } catch { /* already gone */ }
        fn();
    };
    const timer = setTimeout(() =>
        finish(() => { if (!res.headersSent) res.status(504).json({ error: 'estimate timed out' }); }),
        MAPS_ESTIMATE_TIMEOUT_MS);
    const check = () => {
        if (done) return;
        if (/overlap/i.test(out) || /overlap/i.test(err)) {
            finish(() => { if (!res.headersSent) res.status(409).json({ error: 'overlaps an existing region' }); });
            return;
        }
        const est = parseEstimateFrom(out, err);
        if (est) finish(() => { if (!res.headersSent) res.json({ ok: true, ...est }); });
    };
    p.stdout.on('data', (d: Buffer) => { out += d.toString(); check(); });
    p.stderr.on('data', (d: Buffer) => { err += d.toString(); check(); });
    p.on('error', (e) => finish(() => { if (!res.headersSent) res.status(500).json({ error: String(e) }); }));
    p.on('exit', (code) => finish(() => {
        if (res.headersSent) return;
        // K2GO-619: the probe name is new, so a conflict is an overlap. The text check above covers a
        // script baked before EXIT_CONFLICT (it exits 1 with an "overlapping" message).
        if (code === EXIT_CONFLICT) { res.status(409).json({ error: 'overlaps an existing region' }); return; }
        const est = parseEstimateFrom(out, err);
        if (est) res.json({ ok: true, ...est });
        else res.status(500).json({ error: err.trim() || 'no size estimate in output', raw: out.slice(-200) });
    }));
});

// K2GO-566: delete a downloaded region, and the files of an unfinished download of it. 409 when
// another Full Quality Region download or delete holds the box lock (iiab#4574): nothing was deleted.
apiRouter.post('/maps/delete', async (req: Request, res: Response): Promise<void> => {
    const name = String((req.body as { name?: unknown })?.name ?? '').trim();
    if (!REGION_NAME_RE.test(name)) { res.status(400).json({ error: 'invalid region name' }); return; }
    const r = await deleteRegion(name);
    if (r.ok) res.json({ ok: true });
    else if (r.busy) res.status(409).json({ error: 'another map region download or delete is running', busy: true });
    else if (r.timedOut) res.status(504).json({ error: r.error });
    else res.status(500).json({ error: r.error });
});

// K2GO-566: list downloaded FQRs. Upstream dropped the static /maps/extracts.json the app read;
// regions are now <name>.fqr/ dirs. Enumerate them so the in-app manage + delete list works.
apiRouter.get('/maps/regions', (_req: Request, res: Response): void => {
    try {
        res.json({ regions: listFqrRegions() });
    } catch (e) {
        res.status(500).json({ error: e instanceof Error ? e.message : 'could not list regions' });
    }
});

// --- Kiwix: list installed ZIMs + delete (ADFA-5004) ------------------------------------------
// Direct (non-job) ops mirroring /maps/delete; the download itself stays a durable job
// (POST /kiwix/download). Ported from the retired dashboard socket handler (delete_zim): remove the
// .zim from disk, then rebuild the Kiwix library index so the deleted book stops being served.
// Declared before the generic /:type/* routes so these literal paths win.

// The ZIMs currently on disk (name + bytes), newest first. Drives the in-app manage list.
apiRouter.get('/kiwix/library', (_req: Request, res: Response): void => {
    try {
        if (!fs.existsSync(ZIMS_DIR)) { res.json([]); return; }
        const names = fs.readdirSync(ZIMS_DIR);
        const inProgress = new Set(names.filter((f) => f.endsWith('.zim.aria2')).map((f) => f.slice(0, -6)));
        const rows = names
            // K2GO-678: a .zim with its .aria2 beside it is a half file (a Clone from a box older than
            // 1.7.2 can bring one); the app reads this list as "complete on the device".
            .filter((f) => f.endsWith('.zim') && !inProgress.has(f))
            .map((name) => {
                let bytes = 0, mtime = 0;
                try { const st = fs.statSync(path.join(ZIMS_DIR, name)); bytes = st.size; mtime = st.mtimeMs; }
                catch { /* file vanished between readdir and stat — skip */ }
                return { name, bytes, mtime };
            })
            .sort((a, b) => b.mtime - a.mtime);
        res.json(rows);
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'library read failed' });
    }
});

// Delete one installed ZIM, then rebuild the Kiwix index so kiwix-serve stops serving it.
apiRouter.post('/kiwix/delete', (req: Request, res: Response): void => {
    const name = String((req.body as { name?: unknown })?.name ?? '').trim();
    // Strict name + basename guard: only a plain "<file>.zim" inside ZIMS_DIR, never a path.
    if (!ZIM_NAME_RE.test(name) || name !== path.basename(name)) {
        res.status(400).json({ error: 'invalid zim name' }); return;
    }
    const filePath = path.join(ZIMS_DIR, name);
    if (!fs.existsSync(filePath)) { res.status(404).json({ error: 'not found' }); return; }
    try {
        fs.unlinkSync(filePath);
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'delete failed' }); return;
    }
    // No indexer on the box: the file is gone, report success without a reindex.
    if (!fs.existsSync(KIWIX_INDEXER)) { res.json({ ok: true, reindexed: false }); return; }
    // ADFA-5004: don't run a second indexer while a kiwix download/index job is in flight. The jobs
    // engine does NOT serialize (each runner is its own promise) and this delete runs outside it, so
    // spawning iiab-make-kiwix-lib now could race that job's own end-of-run reindex on library.xml
    // (and pick up an incomplete, still-downloading .zim). The file is already unlinked, so the
    // active job's reindex — which reads the current disk state — will reflect the deletion when it
    // finishes. See ADR-4832 (proot/index collisions).
    const kiwixBusy = jobs.list('kiwix').some((j) =>
        j.phase === 'queued' || j.phase === 'downloading' || j.phase === 'indexing' || j.phase === 'processing');
    if (kiwixBusy) { res.json({ ok: true, reindexed: false, deferred: true }); return; }
    // Rebuild the library index — the SAME step the download runner (kiwix.exec.ts) uses to make
    // content show up, so it also makes a deleted ZIM disappear (no kiwix-serve restart needed).
    // We MUST drain stdout/stderr: with the default piped stdio, a chatty indexer fills the ~64KB
    // pipe buffer and blocks forever (never exits, library never rebuilt) — exactly what left a
    // deleted ZIM still served. Its exit code is advisory (kiwix.exec.ts treats it the same), so the
    // unlink is the real signal; we respond when it finishes.
    const idx = spawn(KIWIX_INDEXER, [], { env: { ...process.env } });
    idx.stdout?.on('data', () => { /* drain so the indexer never blocks on a full pipe */ });
    idx.stderr?.on('data', () => { /* drain */ });
    idx.on('error', (e) => { if (!res.headersSent) res.status(500).json({ error: String(e) }); });
    idx.on('exit', () => { if (!res.headersSent) res.json({ ok: true, reindexed: true }); });
});

// K2GO-678: the incomplete ZIM downloads (the partial folder), so Content Manager can show the
// space they take and free it. A file there is never complete: see sockets/kiwix.partials.ts.
apiRouter.get('/kiwix/partials', (_req: Request, res: Response): void => {
    try {
        const views = jobs.list('kiwix')
            .filter((j) => j.phase !== 'done' && j.phase !== 'canceled')
            .map((j) => ({ id: j.id, phase: j.phase, percent: j.percent, ids: jobFiles(j.target) }));
        res.json(listPartials(views));
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'partials read failed' });
    }
});

// K2GO-678: delete one incomplete download. Its job stops first (a running aria2 is killed, a paused
// job is canceled), so nothing writes the file again. One job that downloads other files too is
// refused: the user stops that download first, and no other file is lost.
apiRouter.post('/kiwix/partials/delete', (req: Request, res: Response): void => {
    const name = String((req.body as { name?: unknown })?.name ?? '').trim();
    if (!ZIM_NAME_RE.test(name) || name !== path.basename(name)) {
        res.status(400).json({ error: 'invalid zim name' }); return;
    }
    const holders = jobs.list('kiwix').filter((j) =>
        j.phase !== 'done' && j.phase !== 'canceled' && jobFiles(j.target).includes(name));
    if (holders.some((j) => jobFiles(j.target).length > 1)) {
        res.status(409).json({ error: 'the file is part of a download of several files' }); return;
    }
    // Read the size first: the cancel of a paused job removes the file at once (registerDiscard).
    const freedBytes = listPartials([]).find((p) => p.name === name)?.bytes ?? 0;
    for (const j of holders) jobs.cancel(j.id);
    try {
        discardPartial(name);
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'delete failed' }); return;
    }
    res.json({ ok: true, freedBytes, canceledJobs: holders.map((j) => j.id) });
});

// --- System: dash-node version + self-rebuild (ADFA-5011) -------------------------------------
// The dashboard REST core can rebuild ITSELF from the on-device clone without a rootfs rebuild:
// git fetch+reset -> build in a staging dir -> smoke-test the staged build -> atomically swap it
// live only if it passes (tools/rebuild-dashboard.sh). The rebuild runs DETACHED (setsid) so
// restarting dash-node mid-run never kills it. Declared before the generic /:type/* routes.
const REBUILD_SCRIPT = '/opt/iiab-android/tools/rebuild-dashboard.sh';
const REBUILD_STATUS_FILE = '/var/run/dash-rebuild.status';
// ADFA-5333: cancel support. The script writes its phase (building | promoting) and its session-leader
// pid; cancel is safe (and allowed) only while building — that window never touches the live dashboard.
const REBUILD_PHASE_FILE = '/var/run/dash-rebuild.phase';
const REBUILD_PID_FILE = '/var/run/dash-rebuild.pid';
const REBUILD_LOCK_DIR = '/var/run/dash-rebuild.lock';
// ADFA-5339: the rebuild script's own log; the card's expandable Details tails it. Read-only.
const REBUILD_LOG_FILE = '/var/log/dash-rebuild.log';
// How many trailing lines the Details tail returns. A whole rebuild is tens of lines, so this holds
// the entire log with headroom; the client replaces the panel each poll rather than tracking a cursor.
const REBUILD_LOG_TAIL = 200;
// ADFA-5051: the remote branch that update-check compares against AND the rebuild pulls. Defaults to
// mainline; set K2GO_DASH_BRANCH in the dash-node env to point a test box at a feature branch (e.g.
// to exercise the live self-update before merging to main) without touching code. Keep it unset in
// production so both always track main.
const DASH_BRANCH = process.env.K2GO_DASH_BRANCH || 'main';

// Installed dash-node version (from package.json), so the module card can show it + compare.
apiRouter.get('/system/version', (_req: Request, res: Response): void => {
    try {
        const pkg = JSON.parse(fs.readFileSync(path.join(process.cwd(), 'package.json'), 'utf8'));
        res.json({ version: String(pkg.version || 'unknown') });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'version read failed' });
    }
});

// K2GO-386 / ADR-386 §6: the LIVE firehose signal, the app's SECOND reap trigger (the first is the
// app's own low-disk read). The in-box guard truncates a runaway .log every tick so the disk may never
// go low; but a recurring firehose means an off-proot orphan the box CANNOT stop -- only an app-side
// reap can. maxStreak is the longest run of consecutive ticks a single .log kept refilling past the cap;
// recurring means it has done so at least twice. lastTruncatedAtMs (wall-clock, 0 if never) lets the app
// judge freshness. The state is LIVE in-memory (resets on restart), never a parsed log line -- so a
// restart-resolved firehose reports clean. This is an ALERT only: the app re-probes live growth before
// it reaps (confirm before acting). Localhost-only, like all of /k2go-api.
const FIREHOSE_RECUR_THRESHOLD = 2;
apiRouter.get('/system/disk-guard/firehose', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    const s = getFirehoseState();
    res.json({
        recurring: s.maxStreak >= FIREHOSE_RECUR_THRESHOLD,
        maxStreak: s.maxStreak,
        paths: s.paths,
        lastTruncatedAtMs: s.lastTruncatedAtMs,
        now: Date.now(),
    });
});

// K2GO-451: one answer to "is the recorded rebuild process still alive?", shared by the status read and
// the cancel handler so the dead-pid check lives in one place. 'none' = no pid recorded yet (a just
// started run; never stale), 'dead' = the recorded pid is gone (the script was killed, e.g. a box restart
// mid-build), 'alive' = /proc/<pid> exists (ours, or a recycled unrelated pid: cmdline tells which).
// /proc/<pid>/cmdline is NUL-separated; a substring match on the script name is enough.
function rebuildPidLiveness(): { pid: number; state: 'none' | 'dead' | 'alive'; cmdline: string } {
    let pid = 0;
    try { pid = parseInt(fs.readFileSync(REBUILD_PID_FILE, 'utf8').trim(), 10); } catch { /* no pid yet */ }
    if (!Number.isFinite(pid) || pid <= 1) return { pid: 0, state: 'none', cmdline: '' };
    let cmdline = '';
    try { cmdline = fs.readFileSync(`/proc/${pid}/cmdline`, 'utf8'); } catch { /* process gone / no proc */ }
    if (cmdline === '' && !fs.existsSync(`/proc/${pid}`)) return { pid, state: 'dead', cmdline: '' };
    return { pid, state: 'alive', cmdline };
}

// K2GO-451: reset the rebuild run's state files to a terminal value. 'idle' after a user cancel; 'error'
// when a crashed run (dead pid) is healed, so the app sees a normal failure instead of endless 'running'.
function clearRebuildState(status: 'idle' | 'error'): void {
    try { fs.writeFileSync(REBUILD_STATUS_FILE, status); } catch { /* best effort */ }
    try { fs.rmdirSync(REBUILD_LOCK_DIR); } catch { /* maybe already gone */ }
    try { fs.unlinkSync(REBUILD_PHASE_FILE); } catch { /* maybe already gone */ }
    try { fs.unlinkSync(REBUILD_PID_FILE); } catch { /* maybe already gone */ }
}

// K2GO-451: a live rebuild records its pid within ~1s of taking the lock, so a 'running' with no pid
// recorded past this grace means the script died before (or without) writing one (or never started).
const REBUILD_PID_GRACE_MS = 15_000;

// K2GO-451: read the status file and self-heal a 'running' that no live rebuild backs (the script was
// killed mid-run by a box restart / power loss, so it never wrote a terminal status). Shared by the
// status endpoint and the new-rebuild guard, so a crashed run neither reports a phantom 'running' nor
// blocks a fresh rebuild with 409. The decision is the pure resolveRebuildState; this only does the IO.
function readRebuildStatus(): string {
    let fileState = 'idle';
    try { fileState = fs.readFileSync(REBUILD_STATUS_FILE, 'utf8').trim() || 'idle'; } catch { return 'idle'; }
    if (fileState !== 'running') return fileState;
    const live = rebuildPidLiveness();
    let ageMs = 0;
    if (live.state === 'none') {
        // Age the 'running' from the status file's mtime (written at run start); only needed to tell a
        // just-started run (no pid yet) from one whose script died before recording a pid.
        try { ageMs = Date.now() - fs.statSync(REBUILD_STATUS_FILE).mtimeMs; } catch { ageMs = 0; }
    }
    const r = resolveRebuildState(fileState, live.state, ageMs, REBUILD_PID_GRACE_MS);
    if (r.heal) clearRebuildState('error');
    return r.state;
}

// Current rebuild state: idle | running | done | error (read from the status file the script writes;
// a stale 'running' left by a crashed run is healed to 'error' here).
apiRouter.get('/system/dashboard/rebuild/status', (_req: Request, res: Response): void => {
    res.json({ state: readRebuildStatus() });
});

// ADFA-5339: read-only tail of the rebuild log, for the card's expandable Details. Returns the last
// REBUILD_LOG_TAIL lines (a whole rebuild fits); the client replaces the panel each poll. No file yet
// (no rebuild ever ran) is not an error — it is an empty log. Localhost-only, like all of /k2go-api.
apiRouter.get('/system/dashboard/rebuild/log', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    let lines: string[] = [];
    try {
        const raw = fs.readFileSync(REBUILD_LOG_FILE, 'utf8');
        // Split, drop a trailing empty line, keep the last N. Reading the whole file is fine at this
        // size; if the log ever grows unbounded this is the place to switch to a byte-bounded tail.
        const all = raw.split('\n');
        if (all.length && all[all.length - 1] === '') all.pop();
        lines = all.slice(-REBUILD_LOG_TAIL);
    } catch { /* no log yet: leave lines empty */ }
    res.json({ lines });
});

// --- Forgejo seed (K2GO-417) ------------------------------------------------
// Forgejo installs as a conventional role (runrole). This injects the content
// LIVE (box up, no stop), mirroring the rebuild: a detached script
// (tools/forgejo-seed.sh) runs the orchestration and writes a status + log the
// app polls. includeRepos defaults true (a manual install is treated as full =
// all example repos); false seeds only the admin and org. Localhost-only.
const FORGEJO_SEED_SCRIPT = '/opt/iiab-android/tools/forgejo-seed.sh';
const FORGEJO_SEED_STATUS = '/var/run/forgejo-seed.status';
const FORGEJO_SEED_LOG = '/var/log/forgejo-seed.log';
const FORGEJO_SEED_LOG_TAIL = 200;

apiRouter.post('/forgejo/seed', (req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(FORGEJO_SEED_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (running) { res.status(409).json({ error: 'a forgejo seed is already running' }); return; }
    if (!fs.existsSync(FORGEJO_SEED_SCRIPT)) { res.status(500).json({ error: 'forgejo seed script not found' }); return; }
    const includeRepos = (req.body as { includeRepos?: unknown })?.includeRepos !== false; // default true
    try {
        // setsid => own session, so a pdsm restart of dash-node cannot kill the seed mid-run.
        const child = spawn('setsid', ['bash', FORGEJO_SEED_SCRIPT], {
            detached: true, stdio: 'ignore',
            env: { ...process.env, FORGEJO_SEED_REPOS: includeRepos ? '1' : '0' },
        });
        child.unref();
        // Mark running synchronously before answering, so an immediate poll cannot read a stale state.
        try { fs.writeFileSync(FORGEJO_SEED_STATUS, 'running'); } catch { /* best effort */ }
        res.status(202).json({ ok: true, state: 'running', includeRepos });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not start forgejo seed' });
    }
});

apiRouter.get('/forgejo/seed/status', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    let state = 'idle';
    try { state = fs.readFileSync(FORGEJO_SEED_STATUS, 'utf8').trim() || 'idle'; } catch { /* no file yet */ }
    let lines: string[] = [];
    try {
        const all = fs.readFileSync(FORGEJO_SEED_LOG, 'utf8').split('\n');
        if (all.length && all[all.length - 1] === '') all.pop();
        lines = all.slice(-FORGEJO_SEED_LOG_TAIL);
    } catch { /* no log yet */ }
    res.json({ state, lines });
});

// K2GO-422: read-only Forgejo status for the post-install repos action. All in-process HTTP to the
// forge (no fork), so it answers even if dash-node is off-proot. { reachable, adminExists,
// adminAuthenticable, repos, manageable }.
apiRouter.get('/forgejo/status', async (_req: Request, res: Response): Promise<void> => {
    res.set('Cache-Control', 'no-store');
    try {
        res.json(await forgejoStatus());
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not read forgejo status' });
    }
});

// --- Forgejo refresh (K2GO-422) ---------------------------------------------
// Non-destructive live refresh of the seeded example repos: fast-forward when
// pristine, a clean 3-way merge when the owner committed on the served branch,
// and a skip (left as is) on conflict. The served branch only moves forward, so
// a refresh can never drop a commit. Same detached-script + status/log pattern
// as the seed; no params (it refreshes whatever is already seeded). Localhost-only.
const FORGEJO_REFRESH_SCRIPT = '/opt/iiab-android/tools/forgejo-refresh.sh';
const FORGEJO_REFRESH_STATUS = '/var/run/forgejo-refresh.status';
const FORGEJO_REFRESH_LOG = '/var/log/forgejo-refresh.log';
const FORGEJO_REFRESH_PID = '/var/run/forgejo-refresh.pid';

apiRouter.post('/forgejo/refresh', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(FORGEJO_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (running) { res.status(409).json({ error: 'a forgejo refresh is already running' }); return; }
    if (!fs.existsSync(FORGEJO_REFRESH_SCRIPT)) { res.status(500).json({ error: 'forgejo refresh script not found' }); return; }
    try {
        // setsid => own session, so a pdsm restart of dash-node cannot kill the refresh mid-run.
        const child = spawn('setsid', ['bash', FORGEJO_REFRESH_SCRIPT], {
            detached: true, stdio: 'ignore', env: { ...process.env },
        });
        child.unref();
        // Mark running synchronously before answering, so an immediate poll cannot read a stale state.
        try { fs.writeFileSync(FORGEJO_REFRESH_STATUS, 'running'); } catch { /* best effort */ }
        res.status(202).json({ ok: true, state: 'running' });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not start forgejo refresh' });
    }
});

apiRouter.get('/forgejo/refresh/status', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    let state = 'idle';
    try { state = fs.readFileSync(FORGEJO_REFRESH_STATUS, 'utf8').trim() || 'idle'; } catch { /* no file yet */ }
    let lines: string[] = [];
    try {
        const all = fs.readFileSync(FORGEJO_REFRESH_LOG, 'utf8').split('\n');
        if (all.length && all[all.length - 1] === '') all.pop();
        lines = all.slice(-FORGEJO_SEED_LOG_TAIL);
    } catch { /* no log yet */ }
    // K2GO-422: per-repo outcome counts, so the app can distinguish "updated" / "already up to date" /
    // "some could not be updated" / "could not update any". Derived from the box's own refresh log (the
    // only place that knows each repo's outcome). changed = advanced; problems = conflict or a fetch/push
    // failure (the user reconciles those in the repo web UI); total = repos actually attempted.
    const changed = lines.filter(l =>
        l.includes('refresh fast-forward') || l.includes('refresh merged upstream')).length;
    const problems = lines.filter(l =>
        l.includes('refresh conflict') || l.includes('refresh fetch failed')
        || l.includes('refresh ff push failed') || l.includes('refresh merge push failed')).length;
    const okNoChange = lines.filter(l =>
        l.includes('refresh up-to-date') || l.includes('refresh already ahead')).length;
    res.json({ state, lines, changed, problems, total: changed + okNoChange + problems });
});

// Cancel a running refresh. The wrapper runs under setsid (its own process group), so a SIGKILL to the
// group (kill -pid) stops the shell and the git child it is on. Safe: the refresh only ever fast-forwards
// or writes to a side ref, so a mid-run kill leaves the served branches untouched. No-op if not running.
apiRouter.post('/forgejo/refresh/cancel', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(FORGEJO_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (!running) { res.json({ ok: true, state: 'idle' }); return; }
    let pid = 0;
    try { pid = parseInt(fs.readFileSync(FORGEJO_REFRESH_PID, 'utf8').trim(), 10); } catch { /* no pid */ }
    if (pid > 0) {
        try { process.kill(-pid, 'SIGKILL'); } catch { /* already gone */ }
    }
    // Mark terminal ourselves: the killed wrapper cannot write its own status.
    try { fs.writeFileSync(FORGEJO_REFRESH_STATUS, 'cancelled'); } catch { /* best effort */ }
    res.json({ ok: true, state: 'cancelled' });
});

// --- Add-ons offline gallery refresh (K2GO-99) ------------------------------
// Re-mirror the published Code on the Go add-ons gallery into /library/www/code-addons
// LIVE (box up, no runrole). Same detached-script plus status/log pattern as the Forgejo
// refresh. The wrapper mirrors into a staging dir and swaps it in only on success, so a
// failed or cancelled refresh never replaces the live gallery with a half-mirror. The
// wrapper reuses the role's mirror_addons.py, so install (bake) and refresh (live) share
// one mechanism. Localhost-only.
const ADDONS_REFRESH_SCRIPT = '/opt/iiab-android/tools/code-addons-refresh.sh';
const ADDONS_REFRESH_STATUS = '/var/run/code-addons-refresh.status';
const ADDONS_REFRESH_LOG = '/var/log/code-addons-refresh.log';
const ADDONS_REFRESH_PID = '/var/run/code-addons-refresh.pid';
const ADDONS_REFRESH_LOG_TAIL = 200;

apiRouter.post('/addons/refresh', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(ADDONS_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (running) { res.status(409).json({ error: 'an add-ons refresh is already running' }); return; }
    if (!fs.existsSync(ADDONS_REFRESH_SCRIPT)) { res.status(500).json({ error: 'add-ons refresh script not found' }); return; }
    try {
        // setsid => own session, so a pdsm restart of dash-node cannot kill the refresh mid-run.
        const child = spawn('setsid', ['bash', ADDONS_REFRESH_SCRIPT], {
            detached: true, stdio: 'ignore', env: { ...process.env },
        });
        child.unref();
        // Mark running synchronously before answering, so an immediate poll cannot read a stale state.
        try { fs.writeFileSync(ADDONS_REFRESH_STATUS, 'running'); } catch { /* best effort */ }
        res.status(202).json({ ok: true, state: 'running' });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not start add-ons refresh' });
    }
});

apiRouter.get('/addons/refresh/status', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    let state = 'idle';
    try { state = fs.readFileSync(ADDONS_REFRESH_STATUS, 'utf8').trim() || 'idle'; } catch { /* no file yet */ }
    let lines: string[] = [];
    try {
        const all = fs.readFileSync(ADDONS_REFRESH_LOG, 'utf8').split('\n');
        if (all.length && all[all.length - 1] === '') all.pop();
        lines = all.slice(-ADDONS_REFRESH_LOG_TAIL);
    } catch { /* no log yet */ }
    // K2GO-99 / K2GO-441: mirror_addons.py ends with "done: N downloaded, R reused, K failed"
    // (an optional ", M head-checked" appears only in test runs), and prints "result: up-to-date"
    // when the published set was unchanged, so nothing was pulled. Surface the counts plus
    // up-to-date so the app reports the outcome without parsing the whole log.
    let downloaded = 0;
    let reused = 0;
    let failed = 0;
    let upToDate = false;
    for (const l of lines) {
        const m = l.match(/^done: (\d+) downloaded, (\d+) reused(?:, \d+ head-checked)?, (\d+) failed/);
        if (m) { downloaded = parseInt(m[1], 10); reused = parseInt(m[2], 10); failed = parseInt(m[3], 10); }
        if (l.startsWith('result: up-to-date')) { upToDate = true; }
    }
    res.json({ state, lines, downloaded, reused, failed, upToDate });
});

// Cancel a running refresh. The wrapper runs under setsid (its own process group), so a SIGKILL to
// the group (kill -pid) stops the shell and the mirror child. Safe: the live gallery is only replaced
// after a clean run, so a mid-run kill leaves the served gallery untouched (the partial staging dir is
// cleared on the next refresh). No-op if not running.
apiRouter.post('/addons/refresh/cancel', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(ADDONS_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (!running) { res.json({ ok: true, state: 'idle' }); return; }
    let pid = 0;
    try { pid = parseInt(fs.readFileSync(ADDONS_REFRESH_PID, 'utf8').trim(), 10); } catch { /* no pid */ }
    if (pid > 0) {
        try { process.kill(-pid, 'SIGKILL'); } catch { /* already gone */ }
    }
    // Mark terminal ourselves: the killed wrapper cannot write its own status.
    try { fs.writeFileSync(ADDONS_REFRESH_STATUS, 'cancelled'); } catch { /* best effort */ }
    res.json({ ok: true, state: 'cancelled' });
});

// --- Code on the Go build assets refresh (K2GO-437) -------------------------
// Re-mirror the Code on the Go build assets into /library/www/code-assets LIVE (box up, no
// runrole). Same detached-script plus status/log pattern as the add-ons refresh. The wrapper
// mirrors into a staging dir and swaps it in only on success, so a failed or cancelled refresh
// never replaces the live tree with a half-mirror. The wrapper reuses the role's
// mirror_code_assets.py, so install (bake) and refresh (live) share one mechanism. Localhost-only.
const CODE_ASSETS_REFRESH_SCRIPT = '/opt/iiab-android/tools/code-assets-refresh.sh';
const CODE_ASSETS_REFRESH_STATUS = '/var/run/code-assets-refresh.status';
const CODE_ASSETS_REFRESH_LOG = '/var/log/code-assets-refresh.log';
const CODE_ASSETS_REFRESH_PID = '/var/run/code-assets-refresh.pid';
const CODE_ASSETS_REFRESH_LOG_TAIL = 200;

apiRouter.post('/code-assets/refresh', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(CODE_ASSETS_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (running) { res.status(409).json({ error: 'a build-assets refresh is already running' }); return; }
    if (!fs.existsSync(CODE_ASSETS_REFRESH_SCRIPT)) { res.status(500).json({ error: 'build-assets refresh script not found' }); return; }
    try {
        // setsid => own session, so a pdsm restart of dash-node cannot kill the refresh mid-run.
        const child = spawn('setsid', ['bash', CODE_ASSETS_REFRESH_SCRIPT], {
            detached: true, stdio: 'ignore', env: { ...process.env },
        });
        child.unref();
        // Mark running synchronously before answering, so an immediate poll cannot read a stale state.
        try { fs.writeFileSync(CODE_ASSETS_REFRESH_STATUS, 'running'); } catch { /* best effort */ }
        res.status(202).json({ ok: true, state: 'running' });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not start build-assets refresh' });
    }
});

apiRouter.get('/code-assets/refresh/status', (_req: Request, res: Response): void => {
    res.set('Cache-Control', 'no-store');
    let state = 'idle';
    try { state = fs.readFileSync(CODE_ASSETS_REFRESH_STATUS, 'utf8').trim() || 'idle'; } catch { /* no file yet */ }
    let lines: string[] = [];
    try {
        const all = fs.readFileSync(CODE_ASSETS_REFRESH_LOG, 'utf8').split('\n');
        if (all.length && all[all.length - 1] === '') all.pop();
        lines = all.slice(-CODE_ASSETS_REFRESH_LOG_TAIL);
    } catch { /* no log yet */ }
    // K2GO-437: mirror_code_assets.py ends with "done: N downloaded, R reused, K failed", and prints
    // "result: up-to-date" when nothing changed. Surface the counts plus up-to-date so the app reports
    // the outcome without parsing the whole log.
    let downloaded = 0;
    let reused = 0;
    let failed = 0;
    let upToDate = false;
    for (const l of lines) {
        const m = l.match(/^done: (\d+) downloaded, (\d+) reused, (\d+) failed/);
        if (m) { downloaded = parseInt(m[1], 10); reused = parseInt(m[2], 10); failed = parseInt(m[3], 10); }
        if (l.startsWith('result: up-to-date')) { upToDate = true; }
    }
    res.json({ state, lines, downloaded, reused, failed, upToDate });
});

// Cancel a running refresh. The wrapper runs under setsid (its own process group), so a SIGKILL to
// the group (kill -pid) stops the shell and the mirror child. Safe: the live tree is only replaced
// after a clean run, so a mid-run kill leaves the served tree untouched (the partial staging dir is
// cleared on the next refresh). No-op if not running.
apiRouter.post('/code-assets/refresh/cancel', (_req: Request, res: Response): void => {
    let running = false;
    try { running = fs.readFileSync(CODE_ASSETS_REFRESH_STATUS, 'utf8').trim() === 'running'; } catch { /* none */ }
    if (!running) { res.json({ ok: true, state: 'idle' }); return; }
    let pid = 0;
    try { pid = parseInt(fs.readFileSync(CODE_ASSETS_REFRESH_PID, 'utf8').trim(), 10); } catch { /* no pid */ }
    if (pid > 0) {
        try { process.kill(-pid, 'SIGKILL'); } catch { /* already gone */ }
    }
    // Mark terminal ourselves: the killed wrapper cannot write its own status.
    try { fs.writeFileSync(CODE_ASSETS_REFRESH_STATUS, 'cancelled'); } catch { /* best effort */ }
    res.json({ ok: true, state: 'cancelled' });
});

// Trigger a rebuild. Fire-and-forget: launches the orchestrator DETACHED and returns 202 at once;
// the app then polls /system/version + RestReadiness until the API is back on the new version.
// ADFA-5339: an optional { site: true } also refreshes the served landing page in the same run. The
// site is a SEPARATE artifact with no version of its own — it is deployed by site-updater.sh from the
// same clone the rebuild's git fetch+reset refreshes, in finalize AFTER the core swap verifies live,
// so it matches the new source. It never touches the reported version; a site failure is logged and
// does NOT fail the (already-verified) core update. See ADFA-5339 §semantics.
apiRouter.post('/system/dashboard/rebuild', (req: Request, res: Response): void => {
    // K2GO-451: readRebuildStatus heals a crashed run's stale 'running' first, so a dead rebuild does not
    // block a fresh one with a 409 the user cannot clear.
    if (readRebuildStatus() === 'running') { res.status(409).json({ error: 'a rebuild is already running' }); return; }
    if (!fs.existsSync(REBUILD_SCRIPT)) { res.status(500).json({ error: 'rebuild script not found' }); return; }
    const updateSite = (req.body as { site?: unknown })?.site === true;
    try {
        // setsid => own session, so `pdsm restart dash-node` inside the script can't kill this run.
        // Pass the tracked branch so the REST rebuild and update-check always agree on the source.
        const child = spawn('setsid', ['sh', REBUILD_SCRIPT], {
            detached: true, stdio: 'ignore',
            // ADFA-5339: K2GO_SITE gates the finalize-time site deploy; absent/0 keeps the old behaviour.
            env: { ...process.env, K2GO_BRANCH: DASH_BRANCH, K2GO_SITE: updateSite ? '1' : '0' },
        });
        child.unref();
        // ADFA-5051: mark "running" synchronously here, before we answer. The detached script also sets
        // it, but not until it starts — so a client that polls immediately could otherwise read the
        // PREVIOUS run's "done"/"error" and report a false instant success. Writing it now closes that race.
        try { fs.writeFileSync(REBUILD_STATUS_FILE, 'running'); } catch { /* best effort */ }
        res.status(202).json({ ok: true, state: 'running', site: updateSite });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'could not start rebuild' });
    }
});

// ADFA-5333: cancel an in-flight rebuild cleanly. Safe only while "building" (steps 1-3: git/build/smoke,
// which never touch the live dashboard) — we signal the detached session group (script + yarn/node) to
// stop, its EXIT/TERM trap purges staging, and we reset the state we own so the live version is left
// exactly as it was. Refused once "promoting" (the short dist-swap + restart window) so the swap is never
// interrupted mid-flight, and a no-op when nothing is running.
apiRouter.post('/system/dashboard/rebuild/cancel', (_req: Request, res: Response): void => {
    let state = 'idle';
    try { state = fs.readFileSync(REBUILD_STATUS_FILE, 'utf8').trim() || 'idle'; } catch { /* none */ }
    if (state !== 'running') { res.status(409).json({ error: 'no rebuild running', cancelled: false }); return; }
    let phase = 'building';
    try { phase = fs.readFileSync(REBUILD_PHASE_FILE, 'utf8').trim() || 'building'; } catch { /* default building */ }
    if (phase === 'promoting') { res.status(409).json({ error: 'promoting', promoting: true, cancelled: false }); return; }
    // K2GO-451: the dead-pid check now lives in rebuildPidLiveness() (shared with the status read).
    const live = rebuildPidLiveness();
    if (live.state === 'none') {
        // The run has just started (status is 'running') but hasn't recorded its session pid yet, so we
        // can't signal it. Do NOT claim success or touch the status — the app can retry in a moment.
        res.status(409).json({ error: 'cancel not ready', cancelled: false }); return;
    }
    if (live.state === 'dead') {
        // The run already exited but left stale state (status 'running' with a dead pid) — heal it and
        // report success; there is nothing left to stop.
        clearRebuildState('idle');
        res.status(200).json({ ok: true, cancelled: true }); return;
    }
    if (!live.cmdline.includes('rebuild-dashboard.sh')) {
        // The pid is alive but was recycled by an unrelated process — refuse to signal it.
        res.status(409).json({ error: 'stale pid', cancelled: false }); return;
    }
    try {
        // Signal the whole detached session group; the script's on_cancel/EXIT trap sets status idle and
        // purges staging + lock/phase/pid. We also clear here as belt-and-suspenders.
        try { process.kill(-live.pid, 'SIGTERM'); } catch { /* group already gone */ }
        try { process.kill(live.pid, 'SIGTERM'); } catch { /* leader already gone */ }
        clearRebuildState('idle');
        res.status(200).json({ ok: true, cancelled: true });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'cancel failed', cancelled: false });
    }
});

// ADFA-5026: live "is a newer dash-node available?" check. Unlike /system/version (which reads the
// installed package.json off disk, offline), this compares the installed version against the mainline
// remote: git fetch + read origin/main's static/dashboard/package.json. Everything stays in the rootfs
// clone and reuses its existing git auth (like the rebuild). Network-bound, so it runs with a timeout
// and returns 503 (not 500) when the remote can't be reached, letting the app keep its last-known state.
const UPDATE_CLONE_DIR = '/opt/iiab-android';
const UPDATE_BRANCH = DASH_BRANCH;   // ADFA-5051: same branch the rebuild pulls (K2GO_DASH_BRANCH override)
const UPDATE_PKG_IN_CLONE = 'static/dashboard/package.json';

/** Run git inside the on-device clone with a hard timeout; resolves stdout, rejects on non-zero/timeout. */
function gitInClone(args: string[], timeoutMs: number): Promise<string> {
    return new Promise((resolve, reject) => {
        const p = spawn('git', ['-C', UPDATE_CLONE_DIR, ...args], { stdio: ['ignore', 'pipe', 'pipe'] });
        let out = '', err = '';
        const timer = setTimeout(() => { p.kill('SIGKILL'); reject(new Error('git timed out')); }, timeoutMs);
        p.stdout.on('data', (d) => { out += d; });
        p.stderr.on('data', (d) => { err += d; });
        p.on('error', (e) => { clearTimeout(timer); reject(e); });
        p.on('close', (code) => {
            clearTimeout(timer);
            if (code === 0) resolve(out); else reject(new Error(err.trim() || ('git exited ' + code)));
        });
    });
}

/** True when {@code a} is a strictly newer semantic version than {@code b} (major.minor.patch).
 *  Pre-release/build suffixes are ignored (e.g. "1.1.0-beta" compares as "1.1.0") — fine for the
 *  plain x.y.z versions dash-node uses today; revisit if a suffixed tag is ever shipped. */
function versionGt(a: string, b: string): boolean {
    const pa = a.split('.').map((n) => parseInt(n, 10) || 0);
    const pb = b.split('.').map((n) => parseInt(n, 10) || 0);
    for (let i = 0; i < 3; i++) {
        const x = pa[i] || 0, y = pb[i] || 0;
        if (x !== y) return x > y;
    }
    return false;
}

apiRouter.get('/system/dashboard/update-check', async (_req: Request, res: Response): Promise<void> => {
    let installed = 'unknown';
    try {
        const pkg = JSON.parse(fs.readFileSync(path.join(process.cwd(), 'package.json'), 'utf8'));
        installed = String(pkg.version || 'unknown');
    } catch { /* leave 'unknown'; the remote check below still runs */ }

    // Don't fetch while a rebuild owns the clone (it runs `git reset --hard`): a concurrent fetch
    // could collide on git's locks. Report installed-only and let the app keep its last-known state.
    let rebuilding = false;
    try { rebuilding = fs.readFileSync(REBUILD_STATUS_FILE, 'utf8').trim() === 'running'; } catch { /* no file yet */ }
    if (rebuilding) {
        res.status(503).json({ installed, available: 'unknown', updateAvailable: false, error: 'rebuild in progress' });
        return;
    }

    try {
        await gitInClone(['fetch', '--quiet', 'origin', UPDATE_BRANCH], 20000);
        const remotePkg = await gitInClone(['show', `origin/${UPDATE_BRANCH}:${UPDATE_PKG_IN_CLONE}`], 10000);
        const available = String(JSON.parse(remotePkg).version || 'unknown');
        const updateAvailable = installed !== 'unknown' && available !== 'unknown' && versionGt(available, installed);
        res.json({ installed, available, updateAvailable });
    } catch (e: any) {
        // Offline / no remote / clone missing: not a server fault, and git stderr can echo the remote
        // URL (which may carry the clone's auth token). Keep the detail server-side; return a generic
        // reason. 503 so the app falls back to its last-known state rather than a hard error.
        console.error('[update-check] ' + (e?.message || e));
        res.status(503).json({ installed, available: 'unknown', updateAvailable: false,
            error: 'update check unavailable' });
    }
});

// --- System: in-proot per-service restart for content-service recovery (ADFA-5343, ADR-5343a §10) ---
// A content service wedged after an environment relaunch (kiwix "Unavailable") lost proot's syscall
// emulation by being orphaned off proot. Recover it IN PLACE via `pdsm restart <svc>` inside the one
// living proot — the app must NOT hunt or reap box services (§10 layering). Loopback-only, like the
// whole /k2go-api surface (dash-node-nginx.conf): the on-box callers reach it (the in-proot auto-heal
// watcher, and the app's future module-card Retry backstop); a client device cannot. Fire-and-forget:
// the restart takes a few seconds and the caller re-probes to reflect status, so we answer 202 at once.
apiRouter.post('/system/service/:svc/restart', (req: Request, res: Response): void => {
    const svc = String(req.params.svc || '');
    if (!isRestartableService(svc)) {
        res.status(400).json({ error: 'unknown service', service: svc });
        return;
    }
    restartService(svc);
    res.status(202).json({ ok: true, service: svc, restarting: true });
});

// --- System: privacy switches (K2GO-559) ------------------------------------------------------
// One switch per box service that contacts an outside server on its own. The state is the
// service's own config setting (sockets/privacy.ts). This only writes the config and reports it as
// `pending`; the restart is the user's decision, requested via /system/service/:svc/restart (ADR-5343).
apiRouter.get('/system/privacy', (_req: Request, res: Response): void => {
    try {
        res.json({ services: PRIVACY_SWITCHES.map(readState) });
    } catch (e: any) {
        console.error(`[privacy] read: ${e?.message || e}`);
        res.status(500).json({ error: 'read failed' });
    }
});

apiRouter.post('/system/privacy/:service', (req: Request, res: Response): void => {
    const sw = findSwitch(String(req.params.service || ''));
    if (!sw) { res.status(400).json({ error: 'unknown service' }); return; }
    const outbound = (req.body as { outbound?: unknown })?.outbound;
    if (typeof outbound !== 'boolean') { res.status(400).json({ error: 'outbound must be a boolean' }); return; }
    try {
        if (!readState(sw).installed) { res.status(409).json({ error: 'not installed', service: sw.service }); return; }
        const { state, changed } = applyOutbound(sw, outbound);
        res.json({ ...state, changed });
    } catch (e: any) {
        console.error(`[privacy] ${sw.service}: ${e?.message || e}`);
        res.status(500).json({ error: 'write failed', service: sw.service });
    }
});

// --- Kolibri: readiness, catalogue and selection (ADFA-4949) ----------------------
// Direct (non-job) queries. The download itself is a durable job
// (POST /kolibri/download), which comes free from adding 'kolibri' to VALID_TYPES.
//
// A note on ports and prefixes: nginx exposes Kolibri at /kolibri/ and also routes
// /api/, /content/, /device/ and /learn/ to it on the shared :8085. We talk to
// Kolibri directly on 127.0.0.1:8009 from inside, so there is no collision.

/** Translates a Kolibri failure into the right HTTP status. */
function authStatus(e: unknown): number {
    if (e instanceof KolibriAuthError) {
        switch (e.reason) {
            case 'unreachable': return 503;   // the service is not ready
            case 'credentials': return 401;
            case 'permission': return 403;
            default: return 502;
        }
    }
    // Kolibri answered, but with an error. 502 in every case that is not an auth
    // one: whatever Kolibri's status was, from here it is an upstream we could not
    // get a usable answer from, and echoing its 4xx would blame the app's caller
    // for a request the app itself composed. (This used to read
    // `e.status >= 500 ? 502 : 502` — both arms the same, so the distinction it
    // implied never existed.)
    if (e instanceof KolibriApiError) {
        if (e.status === 401 || e.status === 403) return e.status;
        return 502;
    }
    // The request was well formed but a precondition is not met — the channel is
    // not on the device. That is the caller's state, not a server fault, so it
    // must not be a 500: the readable message would arrive labelled as an
    // internal error, which is as misleading as the bare 500 it replaced.
    if (e instanceof ChannelNotInstalledError) {
        return 409;
    }
    // fetch aborts on timeout (AbortError) or fails to connect (TypeError). That is
    // "Kolibri is not ready", not "our server broke": 503, not 500.
    if (e instanceof Error && (e.name === 'AbortError' || e.name === 'TimeoutError'
        || e instanceof TypeError)) {
        return 503;
    }
    return 500;
}

// El "gate" de arranque: mientras ready sea false, no tiene sentido lanzar jobs.
// Never throws: it always returns a diagnosis with the blockers spelled out.
apiRouter.get('/kolibri/ready', async (_req: Request, res: Response): Promise<void> => {
    try {
        const readiness = await checkReadiness();
        // Always 200: this is a status endpoint, not an operation. The client reads
        // el campo `ready`, no el status.
        res.json(readiness);
    } catch (e: any) {
        res.status(500).json({ ready: false, blockers: [e?.message || 'readiness failed'] });
    }
});

// Extended diagnosis: readiness plus local state (channels, bytes on disk, paths).
apiRouter.get('/kolibri/preflight', async (_req: Request, res: Response): Promise<void> => {
    try {
        res.json(await preflight());
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'preflight failed' });
    }
});

// What is already on the device. A local readonly read: it needs neither a session
// nor Kolibri to be up.
apiRouter.get('/kolibri/channels', (_req: Request, res: Response): void => {
    try {
        res.json(listInstalledChannels());
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'channel list failed' });
    }
});

// Remote catalogue for the wizard's picker. ?keyword= and ?language= are optional.
apiRouter.get('/kolibri/catalog', async (req: Request, res: Response): Promise<void> => {
    try {
        res.json(await browseRemoteChannels({
            keyword: req.query.keyword ? String(req.query.keyword) : undefined,
            language: req.query.language ? String(req.query.language) : undefined,
        }));
    } catch (e: any) {
        res.status(authStatus(e)).json({ error: e?.message || 'catalog fetch failed' });
    }
});

// Resuelve un token (xxxxx-xxxxx) o un UUID a su canal. El usuario copia tokens de
// Studio, pero las tareas exigen el hex de 32.
apiRouter.get('/kolibri/resolve/:identifier', async (req: Request, res: Response): Promise<void> => {
    try {
        res.json(await resolveIdentifier(String(req.params.identifier)));
    } catch (e: any) {
        const status = e instanceof KolibriAuthError ? authStatus(e) : 404;
        res.status(status).json({ error: e?.message || 'not found' });
    }
});

// One level of the channel tree, for choosing subtrees.
// PRECONDICIÓN: los metadatos del canal deben estar ya en la base local, o sea que
// hay que haber importado el canal antes. Es el mismo flujo que la UI de Kolibri:
// metadata first (MB), then the content selection (GB).
apiRouter.get('/kolibri/tree/:channelId', async (req: Request, res: Response): Promise<void> => {
    try {
        const nodeId = req.query.nodeId ? String(req.query.nodeId) : undefined;
        res.json(await browseChannelTree(String(req.params.channelId), nodeId));
    } catch (e: any) {
        res.status(authStatus(e)).json({ error: e?.message || 'tree fetch failed' });
    }
});

// Studio-shaped subtree WITH byte sizes, built from the local DB (ADFA-5094). Distinct from
// /kolibri/tree/:channelId above (granular, for the web wizard, no bytes): the app's
// LocalTreeSource parses this with the same mapper it uses for Studio, so the picker shows
// sizes at every level offline. Node-id keyed; 404 when the channel's metadata is not imported,
// which the app reads as "fall back to Studio".
apiRouter.get('/kolibri/subtree/:nodeId', (req: Request, res: Response): void => {
    const nodeId = String(req.params.nodeId);
    if (!/^[0-9a-f]{32}$/.test(nodeId)) {
        res.status(400).json({ error: 'invalid node id' });
        return;
    }
    try {
        const tree = buildLocalSubtree(nodeId);
        if (!tree) { res.status(404).json({ error: 'channel not imported' }); return; }
        res.json(tree);
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'subtree build failed' });
    }
});

// What a selection still has to transfer, plus free space, for the consent step.
// Body: { channelId, nodeIds?, excludeNodeIds? }
apiRouter.post('/kolibri/estimate', async (req: Request, res: Response): Promise<void> => {
    const body = req.body as { channelId?: unknown; nodeIds?: unknown; excludeNodeIds?: unknown };
    const channelId = String(body?.channelId ?? '').trim();
    if (!channelId) { res.status(400).json({ error: 'channelId required' }); return; }
    try {
        res.json(await estimateSelection(
            channelId,
            Array.isArray(body.nodeIds) ? body.nodeIds.map(String) : undefined,
            Array.isArray(body.excludeNodeIds) ? body.excludeNodeIds.map(String) : undefined,
        ));
    } catch (e: any) {
        res.status(authStatus(e)).json({ error: e?.message || 'estimate failed' });
    }
});

// Borrar un canal. Devuelve el id del job de Kolibri, no del motor local: es una
// a short operation and does not warrant a durable job.
apiRouter.post('/kolibri/delete', async (req: Request, res: Response): Promise<void> => {
    const body = req.body as { channelId?: unknown; channelName?: unknown };
    const channelId = String(body?.channelId ?? '').trim();
    if (!channelId) { res.status(400).json({ error: 'channelId required' }); return; }
    try {
        const jobId = await deleteChannel(channelId,
            body.channelName ? String(body.channelName) : undefined);
        // El id es de Kolibri, no del motor local; se consulta en /kolibri/task/:id.
        res.json({ ok: true, kolibriJobId: jobId, statusUrl: `/kolibri/task/${jobId}` });
    } catch (e: any) {
        res.status(authStatus(e)).json({ error: e?.message || 'delete failed' });
    }
});

// Estado de una tarea lanzada directamente en Kolibri (hoy solo el borrado). Sin
// this, /kolibri/delete returned an id no endpoint knew how to query.
apiRouter.get('/kolibri/task/:id', async (req: Request, res: Response): Promise<void> => {
    try {
        res.json(await getKolibriTask(String(req.params.id)));
    } catch (e: any) {
        const status = e instanceof KolibriApiError && e.status === 404 ? 404 : authStatus(e);
        res.status(status).json({ error: e?.message || 'task lookup failed' });
    }
});

// --- Credenciales de servicios (ADFA-4949) ---------------------------------------
// Lets the webview update the username/password without a rebuild. The password is
// NEVER returned: the GET only says which user is set and where it came from.

apiRouter.get('/credentials/:service', (req: Request, res: Response): void => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    try {
        res.json(describeCredential(service));
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'read failed' });
    }
});

// Validates BEFORE persisting, so the error surfaces in the form where it was made
// rather than half an hour later in a failed download.
//   401 → credenciales rechazadas (no se guarda nada)
//   403 → autentica pero no puede gestionar contenido (no se guarda nada)
//   503 → Kolibri no responde; la capa de arranque debe resolverlo primero
apiRouter.post('/credentials/:service', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }

    const body = req.body as { username?: unknown; password?: unknown };
    const username = String(body?.username ?? '').trim();
    const password = String(body?.password ?? '');
    if (!username || !password) {
        res.status(400).json({ error: 'username and password required' });
        return;
    }

    // Persist + respond in one place so the verified/unverified branches can't drift apart.
    const saveAndRespond = (verified: boolean): void => {
        try {
            setCredential(service, { username, password });
            res.json({ ok: true, verified, service, username });
        } catch (e: any) {
            res.status(500).json({ error: e?.message || 'save failed' });
        }
    };

    // ADFA-5044: Calibre-Web is now validated live too. If it authenticates we save verified; if it
    // rejects the credentials we return 401 (nothing saved); if it's unreachable (not installed yet)
    // we save unverified so the sign-in can be pre-set and applies once the service is up.
    // Note: unlike Kolibri (which also checks canManageContent -> 403), this only checks that the
    // credentials authenticate, not that the account can manage content — Calibre-Web role-checking
    // is a separate, heavier step and login success is a reasonable bar for the admin sign-in.
    if (service === 'calibre') {
        try {
            await verifyCalibreCredentials(username, password);
        } catch (e: any) {
            if (/invalid.*cred/i.test(e?.message || '')) {
                res.status(401).json({ error: 'Calibre-Web rejected these credentials', saved: false });
                return;
            }
            // Service unreachable (not installed/running) or its login form couldn't be parsed. We
            // still save so the sign-in can be pre-set, but log it: a parse failure while the service
            // is up would otherwise be an invisible "saved but never verified".
            console.warn('[credentials] calibre verify skipped: '
                + (e?.message || e) + ' — saving unverified');
            saveAndRespond(false);
            return;
        }
        saveAndRespond(true);
        return;
    }

    // Any other (future) service that has no live check yet is stored as-is.
    if (service !== 'kolibri') {
        saveAndRespond(false);
        return;
    }

    try {
        const check = await verifyCredentials(username, password);
        if (!check.canManageContent) {
            // Telling this apart from "wrong password" saves hours of diagnosis: the
            // usuario existe y la clave es correcta, pero no puede importar contenido.
            res.status(403).json({
                error: `'${username}' autentica pero no tiene permiso para gestionar contenido`,
                saved: false,
            });
            return;
        }
        setCredential('kolibri', { username, password });
        res.json({ ok: true, verified: true, service, username: check.username });
    } catch (e: any) {
        const status = authStatus(e);
        res.status(status).json({
            error: status === 401
                ? 'Kolibri rejected these credentials'
                : (e?.message || 'verification failed'),
            saved: false,
        });
    }
});

// Back to the factory value (or to the environment variable, if one is set).
apiRouter.delete('/credentials/:service', (req: Request, res: Response): void => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    try {
        clearCredential(service);
        res.json({ ok: true, ...describeCredential(service) });
    } catch (e: any) {
        res.status(500).json({ error: e?.message || 'reset failed' });
    }
});

// K2GO-552: change the admin password inside the service itself, or put the factory one back.
// The answer carries only a code (see passwords.ts); the detail stays in the log.
function sendPasswordError(res: Response, service: string, e: unknown): void {
    if (e instanceof PasswordError) {
        console.warn(`[passwords] ${service}: ${e.code}: ${e.message}`);
        res.status(httpStatusFor(e.code)).json({ error: e.code });
        return;
    }
    console.error(`[passwords] ${service}: ${e instanceof Error ? e.message : String(e)}`);
    res.status(500).json({ error: 'set_failed' });
}

apiRouter.get('/credentials/:service/status', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    res.set('Cache-Control', 'no-store');
    res.json(await passwordStatus(service));
});

apiRouter.post('/credentials/:service/password', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    try {
        const verified = await changePassword(service, String((req.body as { password?: unknown })?.password ?? ''));
        res.json({ ok: true, verified, ...describeCredential(service) });
    } catch (e) {
        sendPasswordError(res, service, e);
    }
});

apiRouter.post('/credentials/:service/reset', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    try {
        const verified = await resetPassword(service);
        res.json({ ok: true, verified, ...describeCredential(service) });
    } catch (e) {
        sendPasswordError(res, service, e);
    }
});

// K2GO-649: set a strong random admin password for the service and store it as app-generated. The
// password is returned only when the change verified in sync, which is the one moment it is safe to
// show (see passwords.ts). On an unverified change the app shows "verifying" and reveals it later.
apiRouter.post('/credentials/:service/randomize', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    res.set('Cache-Control', 'no-store');
    try {
        const { verified, username, password } = await randomizePassword(service);
        res.json({ ok: true, verified, service, username, ...(verified ? { password } : {}) });
    } catch (e) {
        sendPasswordError(res, service, e);
    }
});

// K2GO-649: show the stored password, but only when the app generated it and the stored copy signs
// in now (in sync). Any other state is an error code (403 not_generated, 409 mismatch/no_account,
// 503 unreachable) and no value. Relies on /k2go-api staying localhost-only; no-store so the secret
// is not cached.
apiRouter.get('/credentials/:service/reveal', async (req: Request, res: Response): Promise<void> => {
    const service = String(req.params.service);
    if (!isServiceName(service)) { res.status(404).json({ error: 'unknown service' }); return; }
    res.set('Cache-Control', 'no-store');
    try {
        const password = await revealPassword(service);
        res.json({ service, password });
    } catch (e) {
        sendPasswordError(res, service, e);
    }
});

// ADFA-5043: server-side login with the stored creds -> session cookie for the app to inject into the
// WebView (auto-login as box admin: Calibre-Web / Kolibri). Password never leaves the box; no-store so
// the cookie isn't cached; service not installed/ready -> 503 (app then opens the card without a cookie).
// Mints an admin cookie, so it relies on /k2go-api staying localhost-only (nginx deny all in
// dash-node-nginx.conf) — never expose /k2go-api to the LAN.
apiRouter.get('/auth/:service/session', async (req: Request, res: Response): Promise<void> => {
    res.set('Cache-Control', 'no-store');
    const service = String(req.params.service);
    // ADFA-5361: mint the session FOR THE AGENT THAT ASKS. Calibre-Web (Flask-Login) binds a session
    // to a fingerprint of the User-Agent, so a session minted under this process's agent is rejected
    // on the consumer's first request — the identity is dropped, the remember_token deleted, and the
    // caller silently becomes the anonymous Guest. The caller's own User-Agent is that fact: the app
    // sends its WebView's. Missing (a hand-made call) degrades to this process's agent, as before —
    // logged, because "the session mints but never authenticates" is otherwise invisible.
    const consumerUa = req.get('user-agent');
    if (!consumerUa) {
        console.warn(`[auth] ${service}: request carries no User-Agent; the session is minted for `
            + 'this process and will not authenticate another agent');
    }
    try {
        if (service === 'kolibri') {
            const s = await kolibriLogin(undefined, consumerUa);
            res.json({ service: 'kolibri', cookie: s.cookie });
            return;
        }
        if (service === 'calibre' || service === 'books') {
            const s = await getCalibreSession(consumerUa);
            res.json({ service: 'calibre', cookie: s.cookie });
            return;
        }
        if (service === 'forgejo') {
            const s = await forgejoLogin(undefined, consumerUa);
            res.json({ service: 'forgejo', cookie: s.cookie });
            return;
        }
        res.status(404).json({ error: 'unknown service' });
    } catch (e: any) {
        // Keep the detail server-side; the app only needs the status + a generic reason.
        console.error('[auth] ' + (e?.message || e));
        if (e instanceof KolibriAuthError) {
            const status = e.reason === 'credentials' ? 401 : e.reason === 'permission' ? 403 : 503;
            res.status(status).json({ error: 'sign-in failed' });
            return;
        }
        if (e instanceof ForgejoAuthError) {
            const status = e.reason === 'credentials' ? 401 : 503;
            res.status(status).json({ error: 'sign-in failed' });
            return;
        }
        // Calibre login throws generic errors; treat a clear bad-credential signal as 401, else 503.
        const status = /invalid.*cred/i.test(e?.message || '') ? 401 : 503;
        res.status(status).json({ error: 'sign-in failed' });
    }
});

// Start a content job → 202 { ...job }
apiRouter.post('/:type/download', (req: Request, res: Response): void => {
    const type = String(req.params.type);
    if (!isType(type)) { res.status(404).json({ error: 'unknown type' }); return; }
    // kiwix sends { ids: ["file.zim"] }; maps/books send { items: [ {...} ] }.
    const body = req.body as { ids?: unknown; items?: unknown };
    const items: unknown[] = Array.isArray(body?.items)
        ? body.items
        : Array.isArray(body?.ids) ? body.ids : [];
    if (items.length === 0) { res.status(400).json({ error: 'items (or ids) required' }); return; }
    // K2GO-443: these types must run one job at a time: code-assets / code-addons stage into ONE shared
    // tree (/library/www/<type>.new), and forgejo fetches+pushes the same repo set (two concurrent runs
    // would race the staging / the repos). The app re-attaches via start-or-attach; this is the hard guard.
    // K2GO-593: forgejo-bin writes one partial file. K2GO-668: phyphox stages one folder (files.new).
    const SINGLE_RUN_TYPES = ['code-assets', 'code-addons', 'forgejo', 'forgejo-bin', 'phyphox'];
    if (SINGLE_RUN_TYPES.includes(type)
        && jobs.list(type).some((j) =>
            ['queued', 'downloading', 'indexing', 'processing', 'paused'].includes(j.phase))) {
        res.status(409).json({ error: `a ${type} job is already running` });
        return;
    }
    res.status(202).json(toApi(jobs.create(type, items)));
});

// K2GO-682: the size of the next live update of a module, before any download, so the app can show it on
// mobile data. -> { upToDate, bytes } (bytes 0 = not known). Read-only. 404 for a type with no size
// reader (sockets/update-size.ts); 502 when the source cannot be read.
apiRouter.get('/:type/size', (req: Request, res: Response): void => {
    const type = String(req.params.type);
    const read = sizeReader(type);
    if (!read) { res.status(404).json({ error: 'unknown type' }); return; }
    read().then((r) => res.json(r)).catch((e: any) => {
        console.error(`[size] ${type}: ${e?.message || e}`);
        res.status(502).json({ error: 'size not known' });
    });
});

// Poll one job's structured status.
apiRouter.get('/:type/jobs/:id', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    // ADFA-4893: merge the live reconnect state so the poll can surface "Reconnecting n/total".
    // K2GO-682: and the bytes of a running download, for the "done of total" line.
    res.json({ ...toApi(job), ...jobs.retrySnapshot(job.id), ...jobs.bytesSnapshot(job.id) });
});

// Live log tail for a job (ADFA-4879). Opt-in: a client polls ?since=<cursor> and appends the
// returned lines, feeding `next` back as the next `since`. Enables a simple live log over REST.
apiRouter.get('/:type/jobs/:id/log', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    const since = parseInt(String(req.query.since ?? '0'), 10);
    res.json(jobs.getLog(job.id, Number.isFinite(since) ? since : 0));
});

// List a type's jobs (most recent first).
apiRouter.get('/:type/jobs', (req: Request, res: Response): void => {
    const type = String(req.params.type);
    if (!isType(type)) { res.status(404).json({ error: 'unknown type' }); return; }
    res.json(jobs.list(type).map(toApi));
});

// Cancel a running job.
apiRouter.post('/:type/jobs/:id/cancel', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    jobs.cancel(job.id);
    res.json({ ok: true });
});

// ADFA-4894 (control surface): pause / resume / retry over the durable job engine. Pause keeps the
// partial (resume continues from it via --continue / per-item); retry re-runs an errored job. Each
// returns 409 when the job is not in a phase the verb applies to, so the caller reflects real state.
apiRouter.post('/:type/jobs/:id/pause', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    if (!jobs.pause(job.id)) { res.status(409).json({ error: 'job is not pausable in its current phase' }); return; }
    res.json({ ok: true });
});

apiRouter.post('/:type/jobs/:id/resume', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    if (!jobs.resume(job.id)) { res.status(409).json({ error: 'job is not paused' }); return; }
    res.json({ ok: true });
});

apiRouter.post('/:type/jobs/:id/retry', (req: Request, res: Response): void => {
    const job = jobs.get(String(req.params.id));
    if (!job || job.type !== String(req.params.type)) { res.status(404).json({ error: 'not found' }); return; }
    if (!jobs.retry(job.id)) { res.status(409).json({ error: 'job is not in error' }); return; }
    res.json({ ok: true });
});
