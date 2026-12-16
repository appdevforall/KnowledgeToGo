# Rootfs release runbook (K2GO-542)

This runbook takes a rootfs from a bake to production. A production install downloads the
stable `latest_<tier>_<arch>` pointers on R2. Only step 5 moves them.

Workflows (GitHub Actions): "RootFS: 1. pre-build tests", "RootFS: 2. bake + upload",
"RootFS: 3. promote". Detail of each: `.github/workflows/README.md`.

## 1. Before you start

- `main` has every change for this release.
- A change in `static/dashboard` has its dash-node version bump (`package.json` and
  `CHANGELOG.md`). A change in conex-core has its `VERSION` and `CHANGELOG` bump.
- "RootFS: 1. pre-build tests" is green on `main`.
- `binary_version.txt` names the native-binaries release to bake with.
- No release blocker is open for a native binary (PRoot or a program in `jniLibs`).

## 2. Optional: test bake

For an IIAB change, run "RootFS: 2. bake + upload" with mode `test`. It uploads nothing.
Pick one tier and one arch, or `all`. The default layout, `parallel`, is the fastest (about 10 to
25 minutes for each node).

## 3. Dev bake

Run "RootFS: 2. bake + upload" with mode `dev`, tier `all`, arch `all`, layout `parallel`.

A green run means that each image passed:

- the pre-build tests (`tools/rootfs-builder/tests/README.md`);
- the build validation (installer exit code, Ansible PLAY RECAP, no per-box secret);
- the smoke test of the packed tarball (each enabled service answers, `pdsm stop` leaves
  no service process; `tools/rootfs-builder/tests/README.md`);
- the signature checks.

The run writes only the `dev_latest_*` pointers. Production does not change.

Known failures:

| Message | Cause | Action |
|---|---|---|
| `CPU refused a armeabi-v7a test binary` | The job got an arm64 node that cannot run 32-bit code. | Re-run the failed jobs. |
| R2 upload error (`InvalidPart`, timeout) | R2 dropped an upload. The upload already tries 5 times. | Re-run the failed jobs. |
| `InvalidRegionName` from R2 | Seen one time (2026-11-17). A re-run passed. The cause is not known. | Keep the log of the failed run, then re-run. Do not change the region setting without that log. |
| `smoke FAIL` | A service of the image does not work. | Do not promote. Read the smoke lines in the job log. |

## 4. Device checks on the dev channel

The app downloads `dev_latest_*` when the file `enable-rootfs-dev` is in its files
folder (`run-as org.appdevforall.k2go touch files/enable-rootfs-dev`, debug build). The
app never makes this file.

Use one phone with a 64-bit library and one phone with a 32-bit library. On each:

- Install the full tier from zero. The box starts and Home shows the library.
- Open a Wikipedia page, a Kolibri course and a book.
- Maps: get the size of a small region, download it, then delete it.
- Content Exchange: export, import, and share to the other phone.
- Make a backup, then restore it.
- Settings > Authentication shows the warning for the default passwords.
- Turn off the box, then turn it on again.

Remove `enable-rootfs-dev` from the phones at the end.

## 5. Promote

Run "RootFS: 3. promote" with source `dev_latest`, tier `all`, arch `all`, dry run ON.
Read the plan: each pair must pass. Then run it again with dry run OFF. The promotion is a
copy of the tested build, never a rebuild.

## 6. After the promotion

- Check the pointers on the public base: each `latest_<tier>_<arch>.meta4` names the new
  tarball, and the tarball has its `.minisig`.
- Refresh the offline sizes of the app. In `controller/`, run
  `.\gradlew.bat :app:refreshRootfsSizes :app:refreshModuleSizes`. They write
  `controller/app/src/main/assets/rootfs_sizes.csv` and `module_sizes.csv`. Open a PR with
  the two files.

## Roll back

Run "RootFS: 3. promote" with source = the dated tarball of the earlier build
(`k2go_<date>_<tier>_<sha>_<arch>.tar.gz`; it sets the tier and the arch). Dry run first.
The bake keeps the newest 7 builds for each tier and arch.
