// sockets/kiwix.partials.ts - K2GO-678
//
// A ZIM download writes into PARTIAL_DIR. The file moves into ZIMS_DIR only when aria2 ends with
// exit code 0, so every reader of ZIMS_DIR (this API, conex-core, the Kiwix indexer) sees only
// complete files. "Complete" has one rule: the file is in ZIMS_DIR.
//
// Why a missing .aria2 file is no proof: aria2 preallocates the full size and writes its control
// file about 0.3 s later (measured on the Nokia 6, evidence of K2GO-678). A process death in that
// window leaves a full-size file with no control file. With --continue, aria2 also takes such a
// file as complete. So a data file in PARTIAL_DIR with no control file is never resumed and never
// promoted: it is removed before a new download of that file, or by the user from the list.
import fs from 'fs';
import path from 'path';

export const ZIMS_DIR = '/library/zims/content/';
export const PARTIAL_DIR = '/library/zims/partial/';
export const ZIM_NAME_RE = /^[A-Za-z0-9._-]{1,150}\.zim$/;

const SIBLINGS = ['.aria2', '.meta4', '.torrent'];

function unlinkQuiet(p: string): void {
    try { fs.unlinkSync(p); } catch { /* absent */ }
}

/**
 * Moves each stopped download of the old layout (X.zim with X.zim.aria2 in ZIMS_DIR) into
 * PARTIAL_DIR, so it leaves the library and a resume continues it there. Run once at start,
 * before the job engine resumes its jobs. Returns the names it moved.
 */
export function moveLegacyPartials(content = ZIMS_DIR, partial = PARTIAL_DIR): string[] {
    const moved: string[] = [];
    let names: string[];
    try { names = fs.readdirSync(content); } catch { return moved; }
    for (const control of names.filter((n) => n.endsWith('.zim.aria2'))) {
        const zim = control.slice(0, -'.aria2'.length);
        try {
            fs.mkdirSync(partial, { recursive: true });
            for (const n of [zim, ...SIBLINGS.map((s) => zim + s)]) {
                if (fs.existsSync(path.join(content, n))) {
                    fs.renameSync(path.join(content, n), path.join(partial, n));
                }
            }
            moved.push(zim);
        } catch (e) {
            console.log(`[kiwix] could not move the stopped download ${zim}: ${String(e)}`);
        }
    }
    return moved;
}

/** True when ZIMS_DIR has the file and no download of it waits in PARTIAL_DIR. */
export function isComplete(file: string, content = ZIMS_DIR, partial = PARTIAL_DIR): boolean {
    return fs.existsSync(path.join(content, file)) && !fs.existsSync(path.join(partial, file));
}

/** Before aria2 starts on a file: a data file with no control file is not resumable (see top). */
export function dropUnprovenData(file: string, partial = PARTIAL_DIR): void {
    if (!fs.existsSync(path.join(partial, file + '.aria2'))) unlinkQuiet(path.join(partial, file));
}

/** After aria2 ends with 0: one rename on the same volume (atomic, no extra space). */
export function promote(file: string, content = ZIMS_DIR, partial = PARTIAL_DIR): void {
    fs.mkdirSync(content, { recursive: true });
    fs.renameSync(path.join(partial, file), path.join(content, file));
    for (const s of SIBLINGS) unlinkQuiet(path.join(partial, file + s));
}

/** Removes a download of a file and its control files. Never touches ZIMS_DIR. */
export function discardPartial(file: string, partial = PARTIAL_DIR): void {
    for (const n of [file, ...SIBLINGS.map((s) => file + s)]) unlinkQuiet(path.join(partial, n));
}

/** The ZIM file names of a job, from its stored target (a JSON array of ids). */
export function jobFiles(target: string): string[] {
    try {
        const items = JSON.parse(target);
        return Array.isArray(items)
            ? items.filter((x): x is string => typeof x === 'string').map((z) => path.basename(z))
            : [];
    } catch { return []; }
}

export interface PartialZim {
    name: string;
    /** Space on disk now (aria2 preallocates, so about the full size from the start). */
    bytes: number;
    /** The id of the job that downloads it, or null when no job holds it (a lost download). */
    jobId: string | null;
    phase: string | null;
    /** Percent of this file, or -1 when not known (also in a job of several files). */
    percent: number;
}

export interface JobView { id: string; phase: string; percent: number; ids: string[] }

/** The incomplete downloads in PARTIAL_DIR, with the job that holds each one. */
export function listPartials(jobs: JobView[], partial = PARTIAL_DIR): PartialZim[] {
    let names: string[];
    try { names = fs.readdirSync(partial); } catch { return []; }
    return names
        .filter((n) => ZIM_NAME_RE.test(n))
        .map((name) => {
            let bytes = 0;
            try {
                const st = fs.statSync(path.join(partial, name));
                bytes = st.blocks > 0 ? st.blocks * 512 : st.size;
            } catch { /* vanished between readdir and stat */ }
            const job = jobs.find((j) => j.ids.some((id) => path.basename(id) === name));
            return {
                name,
                bytes,
                jobId: job ? job.id : null,
                phase: job ? job.phase : null,
                // The job percent counts all its files: it is the percent of this file only in a job of one file.
                percent: job && job.ids.length === 1 && job.percent >= 0 ? job.percent : -1,
            };
        })
        .sort((a, b) => a.name.localeCompare(b.name));
}
