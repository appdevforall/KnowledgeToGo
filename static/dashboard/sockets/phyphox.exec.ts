// sockets/phyphox.exec.ts - K2GO-668
//
// phyphox "Update APK" runner for the durable job engine. fetch_phyphox.py of the phyphox role is the
// one updater: it asks F-Droid for the newest version, gets the APK and the source tarball from the
// mirrors in fdroid.json, checks each F-Droid signature, and swaps the served folder only at the end.
// The runner only drives it: it maps the "progress:" lines to the job and the exit code to the result.
// Pause and cancel stop the process, and the served files stay. Resume runs the updater again from the
// start (about 20 MB). The page reads version.json, so no page render is necessary.
import { jobs, RunnerContext, CanceledError } from './jobs';
import { stopError } from './aria2-download';
import { ROLE_FILES, roleFiles, parseProgress, percentOf, outcome } from './phyphox-update';
import fs from 'fs';
import path from 'path';

const DEST = '/library/www/phyphox/files';

/** A failed swap must never leave the box with no served files: put the old folder back. */
function restoreOld(): void {
    const old = `${DEST}.old`;
    if (!fs.existsSync(DEST) && fs.existsSync(old)) {
        try { fs.renameSync(old, DEST); } catch { /* best effort */ }
    }
}

const phyphoxRunner: (ctx: RunnerContext) => Promise<void> = async (ctx) => {
    const dir = roleFiles();
    if (!dir) throw new Error(`phyphox role files not found in ${ROLE_FILES.join(' or ')}`);

    ctx.update({ phase: 'downloading', percent: -1, speed: 0, eta: -1, detail: 'phyphox' });

    let lastResult = '';
    let mark = { step: 0, bytes: 0, at: Date.now() };
    const code = await new Promise<number | null>((resolve, reject) => {
        const p = ctx.spawn('python3', [
            path.join(dir, 'fetch_phyphox.py'),
            '--config', path.join(dir, 'fdroid.json'),
            '--key', path.join(dir, 'fdroid-signing-key.asc'),
            '--dest', DEST,
        ]);
        let buf = '';
        const onData = (d: Buffer): void => {
            buf += d.toString();
            let nl: number;
            while ((nl = buf.indexOf('\n')) >= 0) {
                const line = buf.slice(0, nl).trim();
                buf = buf.slice(nl + 1);
                const prog = parseProgress(line);
                if (prog) {
                    const { step, steps, done, total } = prog;
                    const now = Date.now();
                    if (step !== mark.step) mark = { step, bytes: 0, at: now };
                    const secs = (now - mark.at) / 1000;
                    const speed = secs > 0 ? Math.round((done - mark.bytes) / secs) : 0;
                    mark = { step, bytes: done, at: now };
                    ctx.update({ phase: 'downloading', percent: percentOf(step, steps, done, total), speed, eta: -1 });
                } else if (line) {
                    if (line.startsWith('result:')) lastResult = line;
                    ctx.log(line);
                }
            }
        };
        p.stdout?.on('data', onData);
        p.stderr?.on('data', onData);
        p.on('error', reject);
        // 'close', not 'exit': the result comes from the last line, and 'exit' can come before it.
        p.on('close', (exitCode) => resolve(exitCode));
    });

    const se = stopError(ctx);
    if (se) {
        restoreOld();
        if (se instanceof CanceledError) fs.rmSync(`${DEST}.new`, { recursive: true, force: true });
        throw se;
    }
    const result = outcome(code, lastResult);
    if (!result.ok) {
        restoreOld();
        throw new Error(result.detail);
    }
    ctx.update({ phase: 'done', percent: 100, speed: 0, eta: -1, detail: result.detail });
};

jobs.registerRunner('phyphox', phyphoxRunner);

export { phyphoxRunner };
