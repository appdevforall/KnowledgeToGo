# Workflows

GitHub runs only the `*.yml` files in this folder. Retired workflows live in
`../deprecated-workflows/` (review for deletion before 1.3.0).

Name pattern: `Area: N. action`, and the file name follows it (`area-N-action.yml`). A number
means a chain: run the steps in order, or one step calls the next. `Test+` marks a standalone check.

| Name in Actions | File | When it runs | What it changes |
|---|---|---|---|
| App+Play: 1. send candidate to Play Console | `app-play-1-candidate.yml` | Manual, from `main` | Sends the Play AAB to Google review, tags `vX.Y.Z-rc.N`, archives the AAB to R2 |
| App+Play: 2. publish release | `app-play-2-release.yml` | Manual, after Google approves the candidate | Final AAB to the Play beta track, final tag, GitHub Release, website APKs on R2, OTA `update.json`; then calls `app-fdroid-repo.yml` |
| App: publish F-Droid repo | `app-fdroid-repo.yml` | Called by App+Play step 2; manual (staging by default) | F-Droid repo on R2: `fdroid/` (live) or `fdroid-staging/` |
| App: Firebase distribution | `app-firebase.yml` | Each push to `main` or to a branch with a ticket key | Tester build on Firebase |
| Bins: 1. build static (PRoot) | `bins-1-build.yml` | Manual, when `build_static.sh` or `termux-pins.env` changes | New `binaries-*` release (a run on main only); then calls step 2 |
| Bins: 2. archive + retention | `bins-2-archive.yml` | Called by step 1, or manual (dry run option) | Archives binaries to R2, prunes old releases |
| Bins: 32-bit GHA runner capable probe | `bins-32bit-gha-runner-capable-probe.yml` | Manual | Nothing (samples the arm64 runners: can each node run 32-bit ARM code, and the armeabi-v7a smoke test natively; one table of the node types) |
| Bins: build + test (called) | `bins-build-test.yml` | Called by Bins step 1 (pinned sources) and by the Bins canary (pinned and newest upstream) | Nothing (build, smoke test, kernel matrix; the bundle is a run artifact. The smoke test takes an arm64 node that runs 32-bit ARM code first, up to 6 tries, and the build starts only then) |
| Bins: weekly canary | `bins-canary.yml` | Weekly (Sunday) and manual | Nothing (builds and tests two times: with the pins, and with termux-packages HEAD and the newest builder image; a failed run is the alert; the summary has the pinned and the newest source of each package) |
| Content: publish catalogs | `content-catalogs.yml` | Weekly (Monday) and manual | Content catalogs on R2 |
| Deps: build pip wheels | `deps-pip-wheels.yml` | Weekly (Saturday), manual, and each PR that changes `tools/pip-wheels/` | The Python wheels that PyPI does not have for ARM, on R2 (`k2go-apk-repo/pip/`): a run on main, weekly or with `publish`. List: `tools/pip-wheels/build-list.txt`. Nothing is deleted |
| Deps: mirror upstream to R2 | `deps-upstream-mirror.yml` | kiwix-tools: weekly (Sunday) and manual. termux sources: after each run of Bins step 1 and of the Bins canary, or manual with a run ID | Backup copy of upstream build deps on R2: kiwix-tools in `k2go-rootfs/upstream/`, termux sources in `k2go-apk-repo/sources/termux-src/`; nothing is deleted |
| RootFS: 1. pre-build tests | `rootfs-1-prebuild-tests.yml` | Each PR to `main`; also called by step 2 | Nothing (checks only) |
| RootFS: 2. bake + upload | `rootfs-2-bake.yml` | Manual (`test`, `dev`, `publish` modes) | `test`: nothing. `dev`: `dev_latest_*` on R2. `publish`: stable `latest_*` (production) |
| RootFS: 3. promote | `rootfs-3-promote.yml` | Manual (dry run by default) | Copies `dev_latest_*` (or a dated image) to the stable `latest_*` |
| Test+App: CI checks | `test-app-ci.yml` | Each push or PR to `main`/`development` (not docs-only) | Nothing (lint, unit tests, debug build) |
| Test+Bins: bump check | `test-bins-bump.yml` | PR that changes the binaries pin | Nothing (pin and manifest must change together) |
| Test+Dash: typecheck | `test-dash-typecheck.yml` | Push or PR that touches `static/dashboard/` | Nothing (typecheck and unit tests) |

RootFS release steps, from the bake to production and the roll back: `controller/docs/ROOTFS_RELEASE.md`.
