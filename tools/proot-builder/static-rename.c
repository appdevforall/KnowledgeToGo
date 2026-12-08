/*
 * static-rename.c: rename() and renameat() for the static native binaries.
 * Author    : AppDevForAll
 * Copyright : Copyright (c) 2026 AppDevForAll
 *
 * ndk-static-libc.sh puts this object in the NDK libc.a in place of rename.o.
 * Why: the NDK r30 bionic implements rename() and renameat() with the
 * renameat2 syscall only. renameat2 needs Linux 3.15, so on an older kernel
 * (Android 7 phones with Linux 3.10) every rename fails with ENOSYS, and rsync
 * cannot finish a copy (it writes a temporary file, then renames it).
 *
 * renameat2 with flags 0 does the same as renameat, so on ENOSYS this code
 * calls the renameat syscall, which every kernel has. The symbol set is the
 * set of rename.o.
 */
#include <errno.h>
#include <fcntl.h>
#include <sys/syscall.h>
#include <unistd.h>

int renameat(int old_dir, const char* old_path, int new_dir, const char* new_path) {
  long r = syscall(__NR_renameat2, old_dir, old_path, new_dir, new_path, 0);
  if (r == -1 && errno == ENOSYS) {
    r = syscall(__NR_renameat, old_dir, old_path, new_dir, new_path);
  }
  return (int)r;
}

int rename(const char* old_path, const char* new_path) {
  return renameat(AT_FDCWD, old_path, AT_FDCWD, new_path);
}
