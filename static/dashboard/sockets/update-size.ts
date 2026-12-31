// sockets/update-size.ts - K2GO-682
//
// GET /<type>/size: the size of the next live update of a module, before any download, so the app can
// show it on mobile data. Each runner that has a read-only size mode registers its reader here; the
// route asks the reader of its type. A reader runs one script with --size-only and parses its status
// marker ('#status=uptodate' or '#status=stage bytes=N', the same marker as the plan of the runners).
import { spawn } from 'child_process';
import { parsePlan } from './addons-plan';

export type UpdateSize = { upToDate: boolean; bytes: number };
export type SizeReader = () => Promise<UpdateSize>;

const readers = new Map<string, SizeReader>();

export function registerSizeReader(type: string, reader: SizeReader): void {
    readers.set(type, reader);
}

/** The size reader of a job type, or undefined when the type has none (the route answers 404). */
export function sizeReader(type: string): SizeReader | undefined {
    return readers.get(type);
}

/** The time limit of a size read. A source that does not answer ends the read. */
export const SIZE_TIMEOUT_MS = 60_000;

/** Run `python3 <args>` (a --size-only call) and parse its status marker. Rejects on a failure or a time-out. */
export function readSize(args: string[]): Promise<UpdateSize> {
    return new Promise((resolve, reject) => {
        let out = '';
        const p = spawn('python3', args);
        const timer = setTimeout(() => p.kill('SIGKILL'), SIZE_TIMEOUT_MS);
        p.stdout?.on('data', (d: Buffer) => { out += d.toString(); });
        p.on('error', (e) => { clearTimeout(timer); reject(e); });
        // 'close', not 'exit': the marker is the last output, and 'exit' can come before it is read.
        p.on('close', (code, signal) => {
            clearTimeout(timer);
            if (code !== 0) { reject(new Error(signal ? `size read stopped (${signal})` : `size read failed (exit ${code})`)); return; }
            const { upToDate, bytes } = parsePlan(out);
            resolve({ upToDate, bytes });
        });
    });
}
