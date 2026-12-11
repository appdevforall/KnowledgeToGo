# rootfs-builder

Tooling that builds the precompiled IIAB rootfs images the app downloads for fast
installs, by replicating the APK's PRoot environment on a Linux host (no Android
device or emulator needed).

- **`build-iiab-rootfs.sh`** — runs the IIAB Ansible installer under the real
  `libproot.so` with the same flags as `PRootEngine.java` (native when the host CPU
  can run the target, else a QEMU user-static fallback that must be confirmed; for
  armeabi-v7a on arm64 it asks `tools/proot-builder/runner-aarch32-probe.sh`). Validates a clean build
  (Ansible `PLAY RECAP`, key files, `chk` answer-sheet) and packages the rootfs
  plus an integrity manifest.
- **`smoke-rootfs.sh`** (K2GO-542): after a clean build, boots the packed tarball in
  a throwaway copy and probes each service that pdsm enables. A failed probe fails the
  build. Skip it with `--no-smoke`. See [`tests/README.md`](tests/README.md).
- **`iiab_tree_hash.py`** — reference implementation of the rootfs integrity
  digest (`iiab-tree-sha256-v1`); spec frozen in `docs/ROOTFS_MANIFEST.md`.
  Byte-parity with the in-app `deploy/domain/RootfsTreeHash`.
- **`nginx_log_privacy.py`** (K2GO-626): the build validation runs it on the rendered
  nginx config. It fails when an `access_log` can write a variable that is not in its
  `ALLOWED_VARS` list (the one source of what the access log can record).
- **`min_kernel_scan.py`** (K2GO-613): the build validation runs it on the rootfs tree, and
  `bins-build-test.yml` runs it on the native bundle. It reads the minimum kernel of each ARM
  ELF file (glibc ABI tag note, Go version) and fails when a file needs a newer kernel than
  the minimum supported kernel. **`min-kernel.txt`** is the one source of that value and of
  the `allow` lines that accept a binary above it (each line says what covers it). Static
  bionic files have no kernel note: the kernel matrix tests them
  (`tools/proot-builder/kernel-matrix`).

Sibling of [`tools/proot-builder/`](../proot-builder/), which builds the native
binaries the APK ships.
