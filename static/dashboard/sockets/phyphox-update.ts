// sockets/phyphox-update.ts - K2GO-668
//
// The pure parts of the phyphox "Update APK" runner (phyphox.exec.ts): where the role files are, the
// progress lines of fetch_phyphox.py, and the result of a finished run. No job engine here, so the
// unit tests run with no database.
import fs from 'fs';
import path from 'path';

// K2GO-440: prefer the role files of the self-updating clone, so an updater fix ships with the
// dash-node rebuild and no rebake; else the bake-time copy in the ansible roles dir.
export const ROLE_FILES = [
    '/opt/iiab-android/tools/upstream-patches/overlays/roles/phyphox/files',
    '/opt/iiab/iiab/roles/phyphox/files',
];
const NEEDED = ['fetch_phyphox.py', 'fdroid.json', 'fdroid-signing-key.asc'];

/** "progress: <step> <steps> <bytes> <total>"; total is -1 when the server sends no size. */
const PROGRESS = /^progress:\s+(\d+)\s+(\d+)\s+(\d+)\s+(-?\d+)$/;

/** The first role folder that has every file the updater needs, or null. */
export function roleFiles(dirs: string[] = ROLE_FILES): string | null {
    for (const d of dirs) {
        if (NEEDED.every((f) => fs.existsSync(path.join(d, f)))) return d;
    }
    return null;
}

/** K2GO-682: the served documentation folder of the box (phyphox_docs_path of the role). */
export const DOCS_DEST = '/library/www/phyphox/docs';

/**
 * K2GO-682: the updater arguments for the documentation package that docs.json of the role folder
 * pins. None when that folder has no pin with a download address (a role copy from before the pin
 * had one): the run then updates only the APK, as before.
 */
export function docsArgs(dir: string, docsDest: string = DOCS_DEST): string[] {
    const pin = path.join(dir, 'docs.json');
    try {
        const docs = JSON.parse(fs.readFileSync(pin, 'utf8'))?.docs;
        if (typeof docs?.base === 'string' && docs.base) return ['--docs-pin', pin, '--docs-dest', docsDest];
    } catch { /* no pin, or not JSON: the APK only */ }
    return [];
}

/** The numbers of a progress line, or null for another line. */
export function parseProgress(line: string): { step: number; steps: number; done: number; total: number } | null {
    const m = PROGRESS.exec(line.trim());
    if (!m) return null;
    const [step, steps, done, total] = m.slice(1).map((v) => parseInt(v, 10));
    return { step, steps, done, total };
}

/** Percent of the whole update: each file is an equal part (the sizes are not known before). */
export function percentOf(step: number, steps: number, done: number, total: number): number {
    if (steps <= 0 || step < 1) return -1;
    const part = total > 0 ? Math.min(1, done / total) : 0;
    return Math.max(0, Math.min(100, Math.round(((step - 1 + part) / steps) * 100)));
}

/** The job result of a finished updater: 'up to date', 'updated', or the reason of the failure. */
export function outcome(code: number | null, lastResult: string): { ok: boolean; detail: string } {
    if (code === 0) {
        return { ok: true, detail: lastResult.startsWith('result: up-to-date') ? 'up to date' : 'updated' };
    }
    // 3: the update failed and the box still serves a complete version; 1: it serves none.
    const why = lastResult.replace(/^result:\s*/, '') || `the updater ended with exit ${code}`;
    return { ok: false, detail: why };
}

/** K2GO-682: "plan: bytes <n>", the size of both files, before the first download (0 = not known). */
const PLAN = /^plan:\s+bytes\s+(\d+)$/;

export function parsePlanBytes(line: string): number | null {
    const m = PLAN.exec(line.trim());
    return m ? parseInt(m[1], 10) : null;
}

/**
 * K2GO-682: the bytes of the whole update from the progress lines of each file: the files that are done
 * plus the current file, of the plan total (or of the sizes seen so far, when the plan size is not
 * known). A new try of the same file starts again from 0 and adds nothing twice.
 */
export class ByteTally {
    private plan = 0;
    private base = 0;
    private step = 0;
    private last = 0;
    private lastTotal = 0;

    setPlan(bytes: number): void { this.plan = Math.max(0, bytes); }

    add(step: number, done: number, total: number): { done: number; total: number } {
        if (step !== this.step) {
            if (this.step > 0) this.base += Math.max(this.last, this.lastTotal);
            this.step = step;
            this.last = 0;
            this.lastTotal = 0;
        }
        this.last = done;
        this.lastTotal = Math.max(total, 0);
        const all = this.base + done;
        return { done: all, total: Math.max(this.plan, this.base + Math.max(this.lastTotal, done)) };
    }
}
