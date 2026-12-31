# ADR: The mirror script owns the stage and the swap (K2GO-682)

Status: Accepted (the maintainer, 2026-12-31)

Extends: `ADR-updater-self-update-no-rebake.md` (K2GO-440) and
`ADR-updater-progress-resilience.md` (K2GO-443).

## Context

Two paths put the Code on the Go add-ons gallery and the build assets on a box:

- The role run (`runrole code_addons` or `code_assets`): the first install, and a reinstall from
  Module management. It ran the mirror script with `--out <served folder>`, so the script wrote
  straight into the folder that nginx serves. A failure in the middle (no network, a checksum
  mismatch, a stopped process) left a half-written gallery.
- The live update from the app (a dash-node job): the script plans (`--print-aria2-input`) into
  `<served>.new`, aria2 downloads, the script verifies (`--finalize-only`), and then the TypeScript
  runner replaced the served folder. A failure left the old files served.

So two places knew how to replace the served folder, and only one did it safely. The phyphox
script (K2GO-668) already does its own stage and swap. Also, the build-assets plan gave no download
size, so its progress had no total until aria2 learned the sizes.

## Decision

1. The mirror script owns the stage folder and the swap. The stage is always `<served>.new`.
   `swap()` removes aria2 leftovers from the stage, moves the served folder to `<served>.old`,
   moves the stage in, and removes the old folder. If the second rename fails, it puts the old
   folder back.
2. A process that stops between the two renames leaves no served folder, only `<served>.old`. The
   next run of the script puts it back first (`restore_served()`), before it reads or swaps.
3. The role run calls the script with `--serve <served folder>`: the script removes a stage left by
   an earlier run, mirrors into the stage with the served folder as the reuse source, verifies,
   and swaps. When the content is up to date, it stages nothing and the served folder stays.
4. The live job keeps its steps (plan, aria2, finalize) and then calls `--swap --serve <served
   folder>`. The runner has no swap code of its own.
5. The build-assets plan prints the same first line as the add-ons plan: `#status=uptodate`, or
   `#status=stage bytes=N`, where N comes from a HEAD of each changed file (0 when the source gives
   no size). Both runners read it with `parsePlan()`.
6. The two scripts each hold a copy of the swap code (about 30 lines). Each role is copied to the
   box on its own, so one script cannot import the other. One test runs the swap of both scripts.

## Consequences

- A failed role run or a failed live update always leaves the old files served.
- The stall watch of a module install (`ModuleWritePlaces`) also watches `<served>.new`, because
  the role run writes there now.
- Delivery: the scripts and the runners reach a box with the dash-node update (version 1.7.3; the
  `git reset` of the clone carries the scripts, K2GO-440). The role `install.yml` is baked, so the
  role run gets the stage and swap with the next rootfs bake. An old role with a new script still
  works: `--out` mode did not change.
- Old `tools/code-*-refresh.sh` wrappers and their `/addons/refresh` and `/code-assets/refresh`
  routes have their own swap in `tools/lib/updater-refresh.sh`. The current app uses the dash-node
  job, not these routes. Their removal is not part of this change.

## Not in this change (K2GO-682 PR 3)

- One progress line format and one set of exit codes for all scripts, and one generic dash-node
  job type that runs any of them.
- The size prompt in the app on a metered network, which reads the plan size.
- phyphox moves to the same contract after its app PR merges.
