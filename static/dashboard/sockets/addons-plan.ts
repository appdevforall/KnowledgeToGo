// sockets/addons-plan.ts - K2GO-657
//
// Reads the plan of mirror_addons.py and, since K2GO-682, of mirror_code_assets.py (the same first
// line). A file of its own, with no import of the job engine (sqlite), so
// its test runs in `npm test`.
/** The plan that `--print-aria2-input` prints: the status marker line, then the aria2 input (it may be
 *  empty). `bytes` is the size of the downloads, for the overall percent and time left from the first
 *  tick (K2GO-503); 0 = not given (an older mirror), and then the helper uses the totals aria2 learns. */
export function parsePlan(stdout: string): { upToDate: boolean; bytes: number; body: string } {
    const nl = stdout.indexOf('\n');
    const marker = (nl === -1 ? stdout : stdout.slice(0, nl)).trim();
    return {
        upToDate: marker === '#status=uptodate',
        bytes: Number(/ bytes=(\d+)/.exec(marker)?.[1] ?? 0),
        body: (nl === -1 ? '' : stdout.slice(nl + 1)).trim(),
    };
}
