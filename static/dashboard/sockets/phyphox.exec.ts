// sockets/phyphox.exec.ts - K2GO-668
//
// phyphox "Update APK" runner for the durable job engine. fetch_phyphox.py of the phyphox role is the
// one updater: it asks F-Droid for the newest version, gets the APK and the source tarball from the
// mirrors in fdroid.json, checks each F-Droid signature, and swaps the served folder only at the end.
// K2GO-682: it also installs the documentation package that docs.json of the role pins, when the box
// does not serve it (the same code as the role run).
// The runner only drives it: it maps the "progress:" lines to the job and the exit code to the result.
// Pause and cancel stop the process, and the served files stay. Resume runs the updater again from the
// start (about 20 MB). The page reads version.json, so no page render is necessary.
import { jobs, RunnerContext, CanceledError } from './jobs';
import { stopError } from './aria2-download';
import { ROLE_FILES, roleFiles, parseProgress, percentOf, outcome, parsePlanBytes, ByteTally, docsArgs, DOCS_DEST } from './phyphox-update';
import { readSize, registerSizeReader } from './update-size';
import fs from 'fs';
import path from 'path';

const DEST = '/library/www/phyphox/files';

/** A failed swap must never leave the box with no served files: put the old folder back. */
function restoreOld(): void {
    for (const dest of [DEST, DOCS_DEST]) {
        const old = `${dest}.old`;
        if (!fs.existsSync(dest) && fs.existsSync(old)) {
            try { fs.renameSync(old, dest); } catch { /* best effort */ }
        }
    }
}

const phyphoxRunner: (ctx: RunnerContext) => Promise<void> = async (ctx) => {
    const dir = roleFiles();
    if (!dir) throw new Error(`phyphox role files not found in ${ROLE_FILES.join(' or ')}`);

    ctx.update({ phase: 'downloading', percent: -1, speed: 0, eta: -1, detail: 'phyphox' });

    let lastResult = '';
    let mark = { step: 0, bytes: 0, at: Date.now() };
    const tally = new ByteTally();   // K2GO-682: the bytes of both files, for the "done of total" line
    const code = await new Promise<number | null>((resolve, reject) => {
        const p = ctx.spawn('python3', [
            path.join(dir, 'fetch_phyphox.py'),
            '--config', path.join(dir, 'fdroid.json'),
            '--key', path.join(dir, 'fdroid-signing-key.asc'),
            '--dest', DEST,
            ...docsArgs(dir),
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
                    const all = tally.add(step, done, total);
                    if (all.total > 0) {
                        // With the total known, the percent and the time left follow the bytes.
                        const pct = Math.min(99, Math.round((all.done / all.total) * 100));
                        const eta = speed > 0 ? Math.round((all.total - all.done) / speed) : -1;
                        ctx.update({ phase: 'downloading', percent: pct, speed, eta });
                        ctx.reportBytes?.(all.done, all.total);
                    } else {
                        ctx.update({ phase: 'downloading', percent: percentOf(step, steps, done, total), speed, eta: -1 });
                    }
                } else if (line) {
                    const plan = parsePlanBytes(line);
                    if (plan !== null) tally.setPlan(plan);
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
        if (se instanceof CanceledError) {
            for (const dest of [DEST, DOCS_DEST]) fs.rmSync(`${dest}.new`, { recursive: true, force: true });
        }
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

// K2GO-682: the size of the next update (newest F-Droid version against the served one, and a HEAD of
// both files; plus the documentation package when the box does not serve the pin), read-only, for the
// app on mobile data.
registerSizeReader('phyphox', () => {
    const dir = roleFiles();
    if (!dir) return Promise.reject(new Error(`phyphox role files not found in ${ROLE_FILES.join(' or ')}`));
    return readSize([path.join(dir, 'fetch_phyphox.py'), '--size-only',
        '--config', path.join(dir, 'fdroid.json'), '--key', path.join(dir, 'fdroid-signing-key.asc'),
        '--dest', DEST, ...docsArgs(dir), '--retry-wait', '0']);
});

export { phyphoxRunner };
