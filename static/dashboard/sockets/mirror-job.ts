// sockets/mirror-job.ts - K2GO-682
//
// The one runner for the content that a mirror script owns (the Code on the Go add-ons gallery and the
// build assets). Each module gives only its script, its served folder and its extra arguments; the
// steps are the same for all of them (ADR-K2GO-682-script-owns-the-swap):
//   --print-aria2-input: stage what did not change and print the plan. Line 1 is a status marker:
//     '#status=uptodate' (keep the served tree, do not swap) or '#status=stage bytes=N' (the lines after
//     are the aria2 input; they can be EMPTY when only small files changed: still finalize and swap).
//   aria2 downloads the plan into the stage (percent, speed, pause, resume, retry; it checks each file).
//   --finalize-only: check the stage (and build the page of the build assets).
//   --swap --serve SERVE: put the stage in place of the served tree. A failure leaves the old tree served.
//   --size-only (sizeOf): the same status marker, read-only, so the app can show the size first.
// The script is read from the self-updating clone when present (K2GO-440), else the bake-time copy.
import { jobs, RunnerContext, CanceledError, PausedError, JobType } from './jobs';
import { downloadWithAria2, stopError } from './aria2-download';
import { parsePlan } from './addons-plan';
import { spawn } from 'child_process';
import fs from 'fs';

export interface MirrorModule {
    /** The job type and REST name (POST /api/<type>/download, GET /api/<type>/size). */
    type: JobType;
    /** The served folder; the stage is "<serve>.new" (stage_of in the script). */
    serve: string;
    /** The script in the self-updating clone, and the bake-time copy. */
    scriptClone: string;
    scriptBaked: string;
    /** Arguments that every step of this module adds (for example the catalog base of the add-ons). */
    extraArgs: string[];
    /** The detail of the first progress tick. */
    label: string;
}

export const MIRROR_MODULES: MirrorModule[] = [
    {
        type: 'code-addons',
        serve: '/library/www/code-addons',
        scriptClone: '/opt/iiab-android/tools/upstream-patches/overlays/roles/code_addons/files/mirror_addons.py',
        scriptBaked: '/opt/iiab/iiab/roles/code_addons/files/mirror_addons.py',
        extraArgs: ['--serve-base', '/code-addons'],
        label: 'add-ons',
    },
    {
        type: 'code-assets',
        serve: '/library/www/code-assets',
        scriptClone: '/opt/iiab-android/tools/upstream-patches/overlays/roles/code_assets/files/mirror_code_assets.py',
        scriptBaked: '/opt/iiab/iiab/roles/code_assets/files/mirror_code_assets.py',
        extraArgs: [],
        label: 'build assets',
    },
];

export function mirrorModule(type: string): MirrorModule | undefined {
    return MIRROR_MODULES.find((m) => m.type === type);
}

function scriptOf(m: MirrorModule): string {
    return fs.existsSync(m.scriptClone) ? m.scriptClone : m.scriptBaked;
}

function rmrf(p: string): void {
    try { fs.rmSync(p, { recursive: true, force: true }); } catch { /* best effort */ }
}

/** Run one step of the script and resolve with its stdout; rejects (paused/canceled/error) like a download step. */
function runStep(ctx: RunnerContext, script: string, args: string[], capture: boolean): Promise<string> {
    return new Promise<string>((resolve, reject) => {
        let out = '';
        const p = ctx.spawn('python3', [script, ...args]);
        p.stdout?.on('data', (d: Buffer) => { if (capture) out += d.toString(); else ctx.log(d.toString().trim()); });
        p.stderr?.on('data', (d: Buffer) => ctx.log(d.toString().trim()));
        p.on('error', reject);
        p.on('exit', (code, signal) => {
            if (signal === 'SIGKILL' || ctx.isCanceled()) return reject(new CanceledError());
            if (code === 0) return resolve(out);
            reject(new Error(`${args[0]} failed (exit ${code})`));
        });
    });
}

/** A step that is not the download: a stop wins over its own error. */
async function step(ctx: RunnerContext, script: string, args: string[]): Promise<void> {
    try {
        await runStep(ctx, script, args, false);
    } catch (e) {
        const se = stopError(ctx);
        if (se) throw se;
        throw e;
    }
    ctx.throwIfCanceled();
}

export function mirrorRunner(m: MirrorModule): (ctx: RunnerContext) => Promise<void> {
    const STAGE = `${m.serve}.new`;
    return async (ctx) => {
        const script = scriptOf(m);
        if (!fs.existsSync(script)) throw new Error(`mirror script not found: ${script}`);

        // --- Plan. STAGE is NOT cleared first, so a resume keeps its partials; the plan is safe to run again.
        ctx.update({ phase: 'downloading', percent: -1, speed: 0, eta: -1, detail: m.label });
        let planned: string;
        try {
            planned = await runStep(ctx, script,
                ['--print-aria2-input', '--reuse-from', m.serve, '--out', STAGE, ...m.extraArgs], true);
        } catch (e) {
            const se = stopError(ctx);
            if (se instanceof PausedError) throw se;
            if (se instanceof CanceledError) { rmrf(STAGE); throw se; }
            throw e;
        }
        ctx.throwIfCanceled();

        const { upToDate, bytes, body } = parsePlan(planned);
        if (upToDate) {
            rmrf(STAGE);
            ctx.update({ phase: 'done', percent: 100, speed: 0, eta: -1, detail: 'up to date' });
            return;
        }

        // --- Download (aria2). An empty body: only small files changed; still finalize and swap.
        if (body !== '') {
            const inputFile = `${STAGE}/.aria2-input`;
            fs.mkdirSync(STAGE, { recursive: true });
            fs.writeFileSync(inputFile, body + '\n');
            try {
                await downloadWithAria2(ctx, { destDir: STAGE, inputFile, phase: 'downloading', totalBytesHint: bytes });
            } catch (e) {
                const se = stopError(ctx);
                if (se instanceof PausedError) throw se;                     // keep STAGE: resume continues
                if (se instanceof CanceledError) { rmrf(STAGE); throw se; }  // cancel discards the partial
                throw e;                                                     // keep STAGE for a retry
            }
        }
        ctx.throwIfCanceled();

        // --- Check the stage, then swap (the same swap as the role run).
        ctx.update({ phase: 'processing', percent: -1, speed: 0, eta: -1, detail: 'finishing' });
        await step(ctx, script, ['--finalize-only', '--out', STAGE, ...m.extraArgs]);
        ctx.update({ phase: 'processing', percent: 100, speed: 0, eta: -1, detail: 'installing' });
        await step(ctx, script, ['--swap', '--serve', m.serve]);

        ctx.update({ phase: 'done', percent: 100, speed: 0, eta: -1 });
    };
}

/** The time limit of a size read. The add-ons read fetches the catalog and the page; the build-assets
 *  read sends one HEAD per changed file. A source that does not answer ends the read. */
const SIZE_TIMEOUT_MS = 60_000;

/** K2GO-682: the size of the next update, from --size-only. Read-only: it writes nothing and repairs
 *  nothing, so it is safe next to a running job. Rejects when the script fails or times out. */
export function sizeOf(m: MirrorModule): Promise<{ upToDate: boolean; bytes: number }> {
    return new Promise((resolve, reject) => {
        const script = scriptOf(m);
        if (!fs.existsSync(script)) { reject(new Error(`mirror script not found: ${script}`)); return; }
        let out = '';
        const p = spawn('python3', [script, '--size-only', '--reuse-from', m.serve, ...m.extraArgs, '--retry-wait', '0']);
        const timer = setTimeout(() => p.kill('SIGKILL'), SIZE_TIMEOUT_MS);
        p.stdout?.on('data', (d: Buffer) => { out += d.toString(); });
        p.on('error', (e) => { clearTimeout(timer); reject(e); });
        p.on('exit', (code, signal) => {
            clearTimeout(timer);
            if (code !== 0) { reject(new Error(signal ? `size read stopped (${signal})` : `size read failed (exit ${code})`)); return; }
            const { upToDate, bytes } = parsePlan(out);
            resolve({ upToDate, bytes });
        });
    });
}

for (const m of MIRROR_MODULES) jobs.registerRunner(m.type, mirrorRunner(m));
