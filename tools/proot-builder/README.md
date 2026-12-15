# proot-builder

Builds the static native binaries the APK ships in `jniLibs/<arch>/`
(`proot`, `aria2c`, `tar`, `gzip`, `xz`, `rsync`, `nano`, `less`) from
termux-packages, via **`build_static.sh`**. CI workflow
`.github/workflows/bins-1-build.yml` (manual) runs the build and then gates the
release with **`smoke-native-binaries.sh`** (in this directory). The build and the
tests are in `bins-build-test.yml`. The weekly canary `bins-canary.yml` runs them
with the pins and with the newest termux-packages and builder image, and publishes nothing.

## Outputs
- `jniLibs/<arch>/lib*.so` — the binaries (renamed `lib*.so` for APK packaging) + proot loaders.
- `ninja_manifest.json` — per-binary sha256 (integrity).
- `cacert.pem` — Mozilla CA bundle (fetched from curl.se) for aria2c TLS; the app
  also ships it as an asset and passes `--check-certificate=true --ca-certificate=<cacert>`.

## Pinned sources
`termux-pins.env` pins the termux-packages commit and the builder image (by digest).
`make-manifest.sh` writes both in `ninja_manifest.json`. Without the pin, each build took
the newest termux-packages, and an upstream change came in with no review: rsync IDN
(K2GO-414), and NDK r30 on 2026-09-23 (the abort below). Move a pin in its own commit,
and test the new bundle on a phone with Linux older than 4.14 and on a new kernel.

## Source downloads: the K2Go copy on R2
`patch-termux-download.sh` changes `termux_download` of the checkout. Each source comes from its
original host first; samba.org and nano-editor.org also rotate known mirrors (K2GO-544). When the
original fails, the source comes from the K2Go copy on R2 (bucket `k2go-apk-repo`, next to the
binaries archive), found by the recipe SHA-256:
`sources/termux-src/<sha256>/<file>` (K2GO-622, functions in `source-copy.sh`). The recipe
SHA-256 check applies to the copy too, so a file from the copy is the same file.
- Each build writes `output/iiab-sources/sources.tsv` (package, URL, SHA-256) in the checkout,
  and `copies.tsv` for each source that came from the copy. The job summary shows the copies.
- `TERMUX_SOURCE_COPY=off`: the original hosts only. The canary of the newest upstream uses it.
- `mirror-sources.sh <sources.tsv>` puts each missing source on R2 and fails when a source is
  still missing. Nothing on R2 is deleted, so the sources of every pin stay. Each Bins build
  saves its `sources.tsv` as an artifact, and `deps-upstream-mirror.yml` runs the script after
  each run of Bins step 1 and of the canary. So the newest canary copies the sources of a
  future pin before the pin moves, and the first build of a new pin has the copy too.
- The mirror downloads each new source again from its original host. A red mirror run can be
  a host that is down at that time (the next run copies it), or an original file that changed
  (its SHA-256 no longer matches the recipe).
- The weekly canary writes the pinned and the newest source of each package to its summary
  (`source-versions.sh`), so we see when to move the pin.
- Self-tests (no network): `test-source-copy.sh`, `test-mirror-sources.sh`,
  `test-source-versions.sh`.

## Old kernels: the NDK r30 arc4random and rename
A static binary carries the libc.a of the NDK, not the libc of the phone. The NDK r30
`arc4random` aborts when `madvise(MADV_WIPEONFORK)` fails (Linux older than 4.14), and
every static program calls it before `main()`: all static binaries stop at start (exit
134) on those phones. `ndk-static-libc.sh` runs in the builder container before
the first build and puts `static-arc4random.c` in libc.a in place of the two arc4random
members. The restricted AppArmor profile of termux denies writes to the NDK from the
container, so the script writes the changed libc.a to `output/` and `build_static.sh`
copies it in with `docker cp`. The smoke test fails a bundle that still has the abort text.
The NDK r30 `rename` and `renameat` use the `renameat2` syscall only (Linux 3.15), so on
Linux 3.10 rsync cannot finish a copy (ENOSYS). The same script puts `static-rename.c` in
place of `rename.o`: it falls back to the `renameat` syscall on ENOSYS.

## Old kernels: the cost of a PRoot trap (K2GO-645)
Each syscall in the PRoot seccomp filter is a ptrace stop: 0.1 to 2 ms on an old phone. With the
32-bit library and Kolibri running, two traps kept PRoot at 60 % of one core on Linux 3.18 (Galaxy
S7, Android 7) and 75 % on Linux 4.14 (Q8, Android 12). Without them: 11 % and 6 %, and Kolibri
itself goes from 60 % to 25 % and from 54 % to 18 % (A/B/A box measurement, 2026-12-14):
- On Linux older than 5.1, PRoot answers `clock_gettime64` and `clock_nanosleep_time64` (K2GO-607),
  because a static program built for a newer kernel (`kiwix-serve` armhf) has no fallback. The
  dynamic glibc of the box falls back by itself on ENOSYS. `proot-seccomp-low-pc.patch` adds the
  filter flag `FILTER_LOW_PC`: the filter traps these two only when the call comes from the code of
  the program (below the address where PRoot loads the ELF interpreter), not from a shared library.
  Termux applies the patch (`packages/proot/*.patch`) before `termux_step_pre_configure`.
- kompat (`-k`, set by the app) trapped every `futex` call, on every phone and both ABIs, for a
  case that acts only on Linux older than 2.6.22. `build_static.sh` (step 12) removes that entry.

## Static-linking policy
Goal: binaries are statically linked so they don't depend on system libraries.

- **Required static:** `proot`, `tar`, `gzip`, `rsync`, `nano`, `less` — fully
  static; run on any matching-arch Linux and are testable off-device.
- **xz:** links `liblzma` via **libtool**, which swallows a plain `-static`
  (statically links only libtool libs, not libc). It needs **`-all-static` at
  link time only** (a `termux_step_make`). It must NOT be in configure-time
  `LDFLAGS` — configure's raw-clang test rejects `-all-static`
  ("C compiler cannot create executables").
- **aria2c — intentionally DYNAMIC.** `-all-static` makes it static, but a static
  aria2c **cannot resolve DNS off Android**: bionic's resolver needs Android's
  `netd`/`dnsproxyd`, and `--async-dns` is not built (`--without-libcares`). It
  works correctly dynamic on-device, where bionic is always present, and
  networking is its whole job — so we keep it dynamic. Its `cacert.pem` ships in
  the bundle for TLS.

> libtool rule of thumb: a fully static executable needs `-all-static` (a
> libtool-only flag), applied **at link**, never in configure-time `LDFLAGS`.

## Verification — `smoke-native-binaries.sh`
```
smoke-native-binaries.sh --jnilibs <dir-with-jniLibs> --arch arm64-v8a|armeabi-v7a
```
Runs the contract / "answer sheet":
- **static-linkage** (readelf, cross-arch, no execution) for the required set — a
  required binary that is dynamic FAILS the gate; `aria2c` is reported but allowed dynamic;
- **behavioral** round-trips (tar / gzip / xz / rsync), aria2c feature check, and a
  real **proot** launch (probed with the bundle's static `libtar`, so no busybox needed);
- **integrity** (sha256 vs `ninja_manifest.json`).

Run it on a **matching-arch host** for a faithful proot launch (native arm64 -> the
real launch; foreign arch under QEMU -> proot is version-only). On an arm64 host,
armeabi-v7a runs on the CPU's 32-bit mode when `runner-aarch32-probe.sh` says yes
(proot is version-only there too); when it says no, the test stops. A dynamic binary
(e.g. aria2c) can't execute on a plain runner, so its behavioral rows become
integrity-only; **aria2c's real download (TLS+DNS) is validated on-device or in an
Android-emulator job**, never on a plain runner.

## Real kernels: `kernel-matrix/run-kernel-matrix.sh`
```
run-kernel-matrix.sh --jnilibs <dir> [--cache <dir>] [--kernels "3.16 4.4"]
```
The smoke test runs on the new kernel of the runner, and proot only fakes what `uname`
says. A fault that shows only on an old phone kernel passes it (K2GO-594: the NDK r30
`arc4random` aborted on Linux older than 4.14). This script boots the real kernels of
`kernel-matrix/kernels.lock` (3.10, 3.16, 3.18, 4.4, 4.9, 4.15, 4.19, 5.4, 5.10, 5.15, 6.1,
6.6, 6.12, pinned by SHA-256;
the lock file says why each kernel is there) in QEMU and
runs the bundle on both ABIs (armeabi-v7a through the 32-bit compat mode of the arm64
kernel, as on a phone). `guest-init.sh` is the test list. Each test names the
`build_static.sh` customization it covers: static start, the tar/gzip/xz/rsync round-trips,
the proot launch, fork, `fchmodat2`, `futex_time64` and EXITKILL.
The `*-app-filter` tests run proot under a filter like the Android 8 to 10 app filter (SIGSYS
on `clock_gettime64`, `futex_time64` and the proot avoider). `clock_gettime64-app-filter`
(K2GO-597): the probe must get ENOSYS and a real time from its fallback, not a swallowed SIGSYS;
the fault showed on kernels older than 4.8 (4.4 here). `futex_time64-app-filter`: proot must run
futex in place of the trapped call (32-bit Go programs crashed). `futex_time64-timeout-*`: a
wait must last its full timeout (3 x 0.9 s), so proot must copy the timeout in the 32-bit layout.
arm64 3.16 has no seccomp filters, so the filter tests are a SKIP there.
The `app<version>-*` tests (8.1, 9, 10) run under the real app filter of that Android version:
the syscall lists of `kernel-matrix/app-filters.txt` (8.0 has the same lists as 8.1), installed
as bionic `seccomp_policy.cpp` does. `app<version>-filter` checks that the filter traps (a
syscall outside the list gets SIGSYS). `app<version>-start`, `-gzip-tar`, `-xz-tar` and
`-rsync-copy` run the app-side programs under it, as the app runs them. `app<version>-proot-sweep`
calls each newer syscall that the filter traps (statx, rseq, clone3, the 32-bit time64 calls and
others) in proot: each call must give a result or ENOSYS, never SIGSYS. The sweep does not check
the values; the time64 tests under each filter check that a trapped call gives the right time. To make
`app-filters.txt` again from the bionic sources of each release, run
`kernel-matrix/gen-app-filters.py` (its header says how).
The `arm64-lib32` pass runs the 32-bit programs with the arm64 proot and its 32-bit loader (a
32-bit library on the arm64 app, K2GO-571), in both modes (`arm64-lib32` and
`arm64-lib32-nosec`, see below).
Not covered here: an arm64 kernel older than 3.19 with seccomp filters (a vendor 3.18 on a phone).
On such a kernel proot cannot change the syscall number of a 32-bit program, so it runs the call
with arguments that fail and chains the translated call. Check that case on a real phone.

proot runs with the options of the app (`PRootEngine`), and each proot test runs in the two
modes of the app. Both must pass:
- Seccomp on (`<abi>`). When proot aborts with one of the markers of `SeccompFailure.java`, the
  app falls back to `PROOT_NO_SECCOMP=1` (ADFA-5362) and the box runs slower. Here that abort is
  a FAIL (K2GO-617: the fallback hid a proot bug on 3.18 and 4.4).
- Seccomp off (`<abi>-nosec`): the fallback of the app. A phone with a vendor kernel can still
  need it. Its result lines say "seccomp off".

Any other failure, or a VM that does not end, fails the script. In
`bins-1-build.yml` the job `kernel-matrix` (in `bins-build-test.yml`) must pass before `publish`.
The job `min-kernel` (K2GO-613) runs `tools/rootfs-builder/min_kernel_scan.py` on the bundle,
next to the smoke test and the kernel matrix. It fails when a file of the bundle has a note that
asks for a newer kernel than the minimum in `tools/rootfs-builder/min-kernel.txt`.

Needs: `qemu-system-aarch64`, `cpio`, `dpkg-deb`, `curl`, `aarch64-linux-gnu-gcc` and
`arm-linux-gnueabihf-gcc` (for the static probes of `probe.c`). aria2c is dynamic and does
not run in the VM: check it on a device.

## 32-bit ARM on the arm64 runners: `runner-aarch32-probe.sh`
```
runner-aarch32-probe.sh [--require] [--out <file>]
```
The GitHub arm64 runners (`ubuntu-24.04-arm`) are of two node types, and only one runs 32-bit
ARM (AArch32) code. The probe tells in seconds which type the job got: two signals that must
agree (personality `PER_LINUX32`, and the exec of a 96-byte static ARM program), with QEMU binfmt
entries off during the check. With `--require`, a 64-bit-only node stops the job with the
annotation "RUNNER NOT CAPABLE (not a code failure)". Without `--require`, it only gives the answer.
The workflow `Bins: 32-bit GHA runner capable probe` samples the fleet.

The probe is the one source for this fact. It is the first step of the jobs that need 32-bit
code, and `smoke-native-binaries.sh` and `build-iiab-rootfs.sh` ask it before they run
armeabi-v7a code on an arm64 host. What a job does on a 64-bit-only node:
- Bins smoke test (`bins-build-test.yml`): the smoke test takes its node first. Try 1 starts
  with the run, and the build waits until a try holds a capable node (signal artifact
  `arm-ready`). That try keeps the node, waits for the bundle and runs the tests on it. On a
  64-bit-only node a try runs no test and the next try starts at once on another node. When try 6
  also gets such a node (signal `arm-none`), the run fails in minutes, before the build. Steps of
  a try: `.github/actions/bins-smoke-try`. The waits: `wait-run-artifact.sh`.
  Each stop of a try or of the compile wait gives one annotation on the run page. The title says
  what happened, which try, and "(not a code failure)" or "(no test ran)". The text gives the node
  facts from the probe (runner, CPU, VM size), what the run does now, and what to do.
- RootFS bake, armeabi-v7a job (`rootfs-2-bake.yml`): the job stops in seconds, with
  `--require`. Re-run the failed jobs to get another node.

Node types seen (2026-12-10, 4 trial runs, 68 samples):

| CPU (implementer/part) | Azure size | AArch32 | personality | exec | libtar direct | after setup-qemu-action | Samples |
|---|---|---|---|---|---|---|---|
| Neoverse-N2 (0x41/0xd49) | Standard_D4pds_v6 | yes | yes | rc 42 | rc 0 | no arm entry; native, rc 0 | 60 |
| Neoverse-V3 (0x41/0xd84) | Standard_D4pds_v7 | no | EINVAL | ENOEXEC (126) | 126 | `qemu-arm` entry; aborts, rc 134 | 8 |

QEMU user mode does not run our static armv7 binaries on a V3 node, so it is not a fallback.
In trial run 4, the armeabi-v7a smoke test ran natively on all 19 N2 samples (11 passed, 0
failed, mode aarch32), and it stopped on the V3 sample.

## Retention and archive: `binaries-lifecycle.sh`
```
binaries-lifecycle.sh sync|prune      # DRY_RUN=1 reports only
```
`sync` archives every `binaries-*` release to R2 (`binaries/<tag>/`, never deleted).
`prune` deletes old GitHub releases but keeps the newest 6, every tag that a branch or a `v*`
tag pins, and every release not archived yet. `test-binaries-lifecycle.sh` checks these rules
with fake `gh`/`aws` (no network). The workflow `bins-2-archive.yml` runs the test, then
the script; see `controller/docs/UPDATING_NATIVE_BINARIES.md`.

## Tickets
Epic **ADFA-1028** · gate **ADFA-4465** · xz static fix **ADFA-4468** ·
version-adoption umbrella **ADFA-4464**.
Retention and R2 archive: **K2GO-506**. Real-kernel matrix: **K2GO-595**.
32-bit runner probe: **K2GO-635**.
