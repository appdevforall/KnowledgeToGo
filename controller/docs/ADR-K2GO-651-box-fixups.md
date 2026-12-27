# ADR-K2GO-651 : Box fixups reach installed boxes through the dash-node update

- Status: Accepted
- Date: 2026-12-18
- Ticket: K2GO-651
- Author: AppDevForAll

## Decision in one line

A small K2Go change to a file of the box (a "box fixup") is one idempotent script in the repo. The
rootfs bake and each dash-node update run the same script, so an installed box gets the change at
its next dash-node update, with no reinstall.

## Context (facts)

- K2GO-651 (PR 900) slows the Kolibri job checker poll from 0.2 s to 2 s. The bake applies the
  patch (carry patch 0014 and the overlay `kolibri-01-job-check-interval.patch`). On 8 phones the
  idle CPU of Kolibri and PRoot goes down by 60 to 69 %. Only a new install or a reinstall gets
  it: a box that is installed now keeps 0.2 s.
- A reinstall costs the user a large download and much time. It is not a good way to deliver a
  change of one line.
- The app already updates dash-node on the box. `tools/rebuild-dashboard.sh` runs in the box as
  root, from the K2Go clone `/opt/iiab-android`. After "live OK" it finalizes, and in that step it
  already runs `tools/setup-proot-logging.sh` (ADR-386) on each update; a failure there is only a
  warning. That is a box fixup with no name.
- The update runs the `rebuild-dashboard.sh` that is already on the box
  (`POST /system/dashboard/rebuild`); the git fetch is inside it. A new line in that script runs
  only from the update after the one that brings it. But the old script runs
  `setup-proot-logging.sh` from the fetched clone, so new code in that file runs at once. Every
  deploy path runs it: the installer (`iiab-android`, also in the bake, after the IIAB install),
  `rebuild-dashboard.sh` (since dash-node 1.3.0) and `dev-push-dashboard.sh`.
- An apt upgrade of Kolibri replaces `worker.py` and removes the patch.
- Python reads `worker.py` when Kolibri starts. A change to the file has an effect at the next
  start of Kolibri.

## Decision

1. A box fixup is a POSIX sh script in `tools/box-fixups/`, with a number and a name (for example
   `01-kolibri-job-poll.sh`). It prints one result:
   - `APPLIED`: the change is already there. No change.
   - `CHANGED`: the script made the change now.
   - `NOT-APPLICABLE`: the target is not there, or the change does not fit this version. No change.
   The script checks before it changes (for a patch: `patch --dry-run`), so it never leaves a
   partial change.
2. `tools/run-box-fixups.sh` runs the scripts in number order and logs one line per script. A
   script that fails, or prints `NOT-APPLICABLE`, does not stop the next script and does not make
   the caller fail.
3. One source per fixup. The script applies the patch file that is in the repo
   (`tools/box-fixups/01-kolibri-job-poll.patch`). There is no copy.
4. One caller: `setup-proot-logging.sh` starts the runner before its logging work, so every deploy
   path runs the fixups, and an old box runs them at its first update to a version that has them.
   A logging failure does not skip them. The file keeps its name: the old scripts on the boxes call
   it by that name. The same change removes carry patch 0014 (the role task), so the apply logic is
   in one place. The pre-build contract test runs the fixup script itself; the post-bake check stays.
5. A fixup does not restart a service. The change has its effect at the next start of the service
   (the next box start). A fixup that must restart a service now needs its own decision.
   Exception: fixup 05 (K2GO-692) restarts dash-node when its supervisor ignores the stop signal. The
   update restarted dash-node some seconds before, so no work is lost, and it happens one time.
6. A new fixup comes with a dash-node version bump (K2G-2). A box with that version or newer has
   the fixup, or has its `NOT-APPLICABLE` line in `/var/log/dash-rebuild.log`.
7. Design for the slow device (ENG-10). A fixup takes all its files from the clone that the update
   already fetched; it downloads nothing by itself and does not install a package. The one network
   step of the update stays the git fetch at the start, which fails early and changes nothing.
   `run-box-fixups.sh` logs the time of each script. The first fixup is measured on the slowest
   phone that we have (LG K8, 32-bit); a time limit for the runner is set only from those numbers,
   by the maintainer, with a defined exit (the update continues and the log names the script).

## Consequences

- A box with dash-node 1.3.0 or newer gets the 2 s poll at its first update to 1.6.12 or newer,
  and the next box start. The user does not reinstall.
- If an apt upgrade of Kolibri removes the patch, the next dash-node update puts it back.
- A box that never updates dash-node does not get the fixup.
- The list of fixups can grow. A new fixup must: be idempotent, check before it changes, not
  restart a service, take its files from the fetched clone, apply one source file, and have a test
  that shows `APPLIED`, `CHANGED` and `NOT-APPLICABLE` on a copy of its target. A larger change (a
  new package, a data migration) is not a fixup: it needs its own ADR.
- The newest fixups run on every old box that updates. So a fixup checks the state of the box
  itself (is the target there, does the change fit) and needs nothing that an old box may not
  have. Which versions of the app, dash-node and rootfs work together is a separate, later
  decision.
- The bake and the update run the same script, so a baked box and an updated box get the same
  result.
- `static/box-identity/k2go_box_identity.py` clears rows of `job_storage.sqlite3` but does not
  read `worker.py`: no conflict with the first fixup.

## Alternatives not chosen

- Reinstall only: correct, but expensive for the user, and an apt upgrade still removes the patch.
- The app applies the patch through a box shell: the app then has to know box files, and the box
  state gets a second owner.
- A dash-node job at each box start: more work at each start and a second trigger. The update is
  the delivery point that exists now.
