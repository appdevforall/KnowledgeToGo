/*
 * probe.c: raw system calls for the kernel matrix (K2GO-595).
 * Author    : AppDevForAll
 * Copyright : Copyright (c) 2026 AppDevForAll
 *
 * Calls one system call by number, so the test sees what the kernel (or proot) does with it, with
 * no libc fallback in between. Exit 0 = the call worked, 38 = ENOSYS (the kernel does not have it),
 * 1 = another error, 2 = usage.
 *   probe futex_time64          syscall 422 (32-bit ARM only), FUTEX_WAKE on a local word
 *   probe fchmodat2 <path>      syscall 452, mode 0640
 *   probe clock_gettime64       syscall 403 (32-bit ARM only) as glibc calls it: on ENOSYS, fall
 *                               back to clock_gettime. Exit 0 only for a real time.
 *   probe clock_gettime64-nofallback
 *                               syscall 403 (32-bit ARM only) as a static glibc for Linux 5.4+
 *                               calls it: no fallback. Exit 0 only when the realtime and the
 *                               monotonic time are within 2 s of clock_gettime (263).
 *   probe futex_time64-timeout  syscall 422 FUTEX_WAIT, 3 times with a 0.9 s timeout; exit 0 only
 *                               when the 3 waits take 2 to 5 s (a wrong timespec waits 0 s).
 *                               The timespecs of the time64 tests have a high half of nsec that
 *                               is not 0, as glibc leaves it: proot must ignore it, as the kernel.
 *   probe clock_nanosleep_time64
 *                               syscall 407 (32-bit ARM only), 2 relative and 1 absolute sleep of
 *                               0.9 s; exit 0 only when they take 2 to 5 s (a sleep that fails or
 *                               returns at once is the busy loop of a static glibc for Linux 5.4+)
 *   probe seccomp-trap <n,n> <command...>
 *                               install a filter that traps (SIGSYS) these 32-bit ARM syscalls,
 *                               as the Android app filter does, then run the command in its place
 *   probe app-filter <file> <version> <command...>
 *                               install the app filter of that Android version (8.0 to 10): the
 *                               syscalls of app-filters.txt pass, all others get SIGSYS, as
 *                               bionic seccomp_policy.cpp does. Then run the command in its place
 *   probe statx                 syscall statx on "/", with no fallback
 *   probe sweep                 call each newer syscall that the app filter of Android 8 to 10
 *                               traps, one per child process, with arguments that do no work.
 *                               It prints the calls that kill their child. Exit 0 only when
 *                               no child is killed by a signal: in proot, a
 *                               trapped call must give ENOSYS (glibc then uses its fallback).
 *                               It does not check the values: a wrong value after a trapped
 *                               call shows in the time64 tests (clock_gettime64, futex_time64,
 *                               clock_nanosleep_time64).
 */
#include <errno.h>
#include <fcntl.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <signal.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/wait.h>

#define NR_FUTEX_TIME64 422 /* 32-bit ABIs only; Linux 5.1 */
#define NR_FCHMODAT2 452    /* Linux 6.6 */
#define NR_CLOCK_GETTIME64 403 /* 32-bit ABIs only; Linux 5.1 */
#define NR_CLOCK_GETTIME_ARM 263
#define NR_CLOCK_NANOSLEEP_TIME64 407 /* 32-bit ABIs only; Linux 5.1 */
/* The nsec field of a 64-bit timespec, with a high half that is not 0. For a 32-bit ABI the kernel
 * reads only the low 32 bits, and glibc does not set the high half (padding). */
#define NSEC_PADDED(n) ((int64_t)(((uint64_t)0x5eadbeef << 32) | (uint32_t)(n)))
#define FUTEX_WAKE_OP_CODE 1
#define MAX_TRAPS 8
#define MAX_RANGES 400 /* per arch; app-filters.txt has fewer than 120 */
#ifndef AUDIT_ARCH_AARCH64
#define AUDIT_ARCH_AARCH64 0xc00000b7
#endif

/* Trap the listed syscall numbers of the 32-bit ARM ABI; allow all else. The filter stays on the
 * command and its children (proot and its tracees), as the app filter does on Android. */
static int seccomp_trap(const char* list, char** cmd) {
  struct sock_filter f[5 + 2 * MAX_TRAPS];
  unsigned short n = 0;
  long nr[MAX_TRAPS];
  int count = 0;
  char* copy = strdup(list);
  for (char* t = strtok(copy, ","); t != NULL && count < MAX_TRAPS; t = strtok(NULL, ",")) {
    nr[count++] = strtol(t, NULL, 10);
  }
  free(copy);
  f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
  f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_ARM, 1, 0);
  f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
  f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
  for (int i = 0; i < count; i++) {
    f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)nr[i], 0, 1);
    f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
  }
  f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
  struct sock_fprog prog = {n, f};
  if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0 ||
      prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog, 0, 0) != 0) {
    printf("seccomp filter: errno=%d (%s)\n", errno, strerror(errno));
    return 1;
  }
  execvp(cmd[0], cmd);
  printf("exec %s: errno=%d (%s)\n", cmd[0], errno, strerror(errno));
  return 1;
}

/* The allowed ranges of one arch for one Android version, from app-filters.txt. */
static int load_ranges(const char* path, const char* version, const char* arch, uint32_t* lo, uint32_t* hi) {
  FILE* fp = fopen(path, "r");
  if (fp == NULL) return -1;
  char* line = NULL;
  size_t cap = 0;
  int count = -1;
  while (count < 0 && getline(&line, &cap, fp) > 0) {
    if (line[0] == '#') continue;
    char* save = NULL;
    char* v = strtok_r(line, " \n", &save);
    char* a = strtok_r(NULL, " \n", &save);
    if (v == NULL || a == NULL || strcmp(v, version) != 0 || strcmp(a, arch) != 0) continue;
    count = 0;
    for (char* t = strtok_r(NULL, " \n", &save); t != NULL; t = strtok_r(NULL, " \n", &save)) {
      if (count == MAX_RANGES) {
        count = -2;
        break;
      }
      char* dash = strchr(t, '-');
      lo[count] = (uint32_t)strtoul(t, NULL, 10);
      hi[count] = dash != NULL ? (uint32_t)strtoul(dash + 1, NULL, 10) : lo[count];
      /* emit_ranges needs sorted ranges that do not touch: else the filter is wrong. */
      if (hi[count] < lo[count] || hi[count] == UINT32_MAX || (count > 0 && lo[count] <= hi[count - 1] + 1)) {
        count = -2;
        break;
      }
      count++;
    }
  }
  free(line);
  fclose(fp);
  return count;
}

/* Allow the syscall number in the accumulator when it is in one of the ranges (sorted), else
 * SIGSYS. 4 statements per range, so each jump is short. */
static unsigned short emit_ranges(struct sock_filter* f, unsigned short n, const uint32_t* lo, const uint32_t* hi, int count) {
  f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
  for (int i = 0; i < count; i++) {
    f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, hi[i] + 1, 3, 0); /* above: next range */
    f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, lo[i], 0, 1);
    f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
  }
  f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
  return n;
}

/* The app filter of bionic (seccomp_policy.cpp, Android 8.0 to 10): one filter for 32-bit and
 * 64-bit app processes. arm64 calls go to the arm64 list, 32-bit ARM calls to the arm list, all
 * other arches get SIGSYS. The filter stays on the command and its children, as on Android. */
static int app_filter(const char* path, const char* version, char** cmd) {
  static uint32_t lo64[MAX_RANGES], hi64[MAX_RANGES], lo32[MAX_RANGES], hi32[MAX_RANGES];
  static struct sock_filter f[8 + 8 * MAX_RANGES];
  int n64 = load_ranges(path, version, "arm64", lo64, hi64);
  int n32 = load_ranges(path, version, "arm", lo32, hi32);
  if (n64 <= 0 || n32 <= 0) {
    printf("app filter %s: no valid arm64 and arm lists in %s (missing, unsorted or too long)\n", version, path);
    return 2;
  }
  unsigned short n = 0;
  f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
  f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_ARM, 0, 1);
  unsigned short to_arm = n;
  f[n++] = (struct sock_filter)BPF_STMT(BPF_JMP | BPF_JA, 0); /* set below: the arm list */
  f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0);
  f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
  n = emit_ranges(f, n, lo64, hi64, n64);
  f[to_arm].k = n - to_arm - 1;
  n = emit_ranges(f, n, lo32, hi32, n32);
  struct sock_fprog prog = {n, f};
  if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0 ||
      prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog, 0, 0) != 0) {
    printf("app filter %s: errno=%d (%s)\n", version, errno, strerror(errno));
    return 1;
  }
  execvp(cmd[0], cmd);
  printf("exec %s: errno=%d (%s)\n", cmd[0], errno, strerror(errno));
  return 1;
}

/* Syscalls that the app filter of Android 8 to 10 traps and that a newer glibc or program can
 * call: the time64 calls of 32-bit ARM, statx, rseq, clone3 and others. Each argument list fails
 * at once (EBADF, EFAULT, EINVAL) or does nothing; a bad timeout pointer stops a wait. */
struct sweep_call {
  const char* name;
  long nr;
  long a[6];
};
static const struct sweep_call SWEEP[] = {
#if defined(__arm__)
    {"membarrier", 389, {0, 0, 0, 0, 0, 0}},
    {"statx", 397, {AT_FDCWD, 0, 0, 0x7ff, 0, 0}},
    {"rseq", 398, {0, 0, 0, 0, 0, 0}},
    {"clock_gettime64", 403, {CLOCK_MONOTONIC, 0, 0, 0, 0, 0}},
    {"clock_getres_time64", 406, {CLOCK_MONOTONIC, 0, 0, 0, 0, 0}},
    {"clock_nanosleep_time64", 407, {CLOCK_MONOTONIC, 0, 0, 0, 0, 0}},
    {"timer_gettime64", 408, {-1, 0, 0, 0, 0, 0}},
    {"timer_settime64", 409, {-1, 0, 0, 0, 0, 0}},
    {"timerfd_gettime64", 410, {-1, 0, 0, 0, 0, 0}},
    {"timerfd_settime64", 411, {-1, 0, 0, 0, 0, 0}},
    {"utimensat_time64", 412, {-1, 0, 0, 0, 0, 0}},
    {"pselect6_time64", 413, {1, 0, 0, 0, 1, 0}},
    {"ppoll_time64", 414, {0, 0, 1, 0, 8, 0}},
    {"io_pgetevents_time64", 416, {0, 0, 0, 0, 0, 0}},
    {"recvmmsg_time64", 417, {-1, 0, 0, 0, 0, 0}},
    {"mq_timedsend_time64", 418, {-1, 0, 0, 0, 0, 0}},
    {"mq_timedreceive_time64", 419, {-1, 0, 0, 0, 0, 0}},
    {"semtimedop_time64", 420, {-1, 0, 0, 0, 0, 0}},
    {"rt_sigtimedwait_time64", 421, {0, 0, 0, 8, 0, 0}},
    {"futex_time64", 422, {0, FUTEX_WAKE_OP_CODE, 1, 0, 0, 0}},
    {"sched_rr_get_interval_time64", 423, {0, 0, 0, 0, 0, 0}},
#else
    {"membarrier", 283, {0, 0, 0, 0, 0, 0}},
    {"statx", 291, {AT_FDCWD, 0, 0, 0x7ff, 0, 0}},
    {"io_pgetevents", 292, {0, 0, 0, 0, 0, 0}},
    {"rseq", 293, {0, 0, 0, 0, 0, 0}},
#endif
    {"pidfd_send_signal", 424, {-1, 0, 0, 0, 0, 0}},
    {"io_uring_setup", 425, {0, 0, 0, 0, 0, 0}},
    {"pidfd_open", 434, {0, 0, 0, 0, 0, 0}},
    {"clone3", 435, {0, 0, 0, 0, 0, 0}},
    {"close_range", 436, {1000, 1001, 0, 0, 0, 0}},
    {"openat2", 437, {AT_FDCWD, 0, 0, 0, 0, 0}},
    {"faccessat2", 439, {AT_FDCWD, 0, 0, 0, 0, 0}},
    {"epoll_pwait2", 441, {-1, 0, 0, 0, 0, 0}},
};

static int sweep(void) {
  int bad = 0;
  for (size_t i = 0; i < sizeof(SWEEP) / sizeof(SWEEP[0]); i++) {
    const struct sweep_call* c = &SWEEP[i];
    fflush(stdout);
    pid_t pid = fork();
    if (pid == 0) {
      alarm(10);
      syscall(c->nr, c->a[0], c->a[1], c->a[2], c->a[3], c->a[4], c->a[5]);
      _exit(0);
    }
    int st = 0;
    if (pid < 0 || waitpid(pid, &st, 0) != pid) {
      printf("%s (%ld): fork or wait failed, errno %d\n", c->name, c->nr, errno);
      bad++;
    } else if (WIFSIGNALED(st)) {
      printf("%s (%ld): KILLED by signal %d%s\n", c->name, c->nr, WTERMSIG(st),
             WTERMSIG(st) == SIGSYS ? " (SIGSYS: the trap reached the program)" : "");
      bad++;
    }
  }
  printf("sweep: %zu calls, %d killed by a signal\n", sizeof(SWEEP) / sizeof(SWEEP[0]), bad);
  return bad == 0 ? 0 : 1;
}

static int result(long r) {
  if (r >= 0) return 0;
  printf("errno=%d (%s)\n", errno, strerror(errno));
  return errno == ENOSYS ? 38 : 1;
}

#if defined(__arm__)
/* The layout that clock_gettime (263) writes: 32-bit fields. The libc struct timespec can have a
 * 64-bit time_t (Ubuntu 24.04 armhf builds with _TIME_BITS=64), and then the kernel fills only its
 * first half: the times were wrong as soon as the nanoseconds were not 0. */
struct ts32 { int32_t sec; int32_t nsec; };
static int mono32(struct ts32* t) {
  return syscall(NR_CLOCK_GETTIME_ARM, CLOCK_MONOTONIC, t) == 0 ? 0 : -1;
}
static long ms_between(const struct ts32* a, const struct ts32* b) {
  return (b->sec - a->sec) * 1000L + (b->nsec - a->nsec) / 1000000L;
}
#endif

int main(int argc, char** argv) {
  if (argc == 2 && strcmp(argv[1], "futex_time64") == 0) {
#if defined(__arm__)
    int word = 0;
    return result(syscall(NR_FUTEX_TIME64, &word, FUTEX_WAKE_OP_CODE, 1, NULL, NULL, 0));
#else
    printf("futex_time64 exists only on 32-bit ABIs\n");
    return 2;
#endif
  }
  if (argc == 3 && strcmp(argv[1], "fchmodat2") == 0) {
    return result(syscall(NR_FCHMODAT2, AT_FDCWD, argv[2], 0640, 0));
  }
  if (argc == 2 && strcmp(argv[1], "clock_gettime64") == 0) {
#if defined(__arm__)
    /* proot emulates getcwd and voids it, so the trapped avoider syscall comes first, as in node. */
    char cwd[256];
    if (getcwd(cwd, sizeof(cwd)) == NULL) return result(-1);
    struct { int64_t sec; int64_t nsec; } ts64 = {0, 0};
    long r = syscall(NR_CLOCK_GETTIME64, CLOCK_MONOTONIC, &ts64);
    if (r == -1 && errno == ENOSYS) {
      struct ts32 ts = {0, 0};
      if (mono32(&ts) != 0) return result(-1);
      ts64.sec = ts.sec;
      ts64.nsec = ts.nsec;
    } else if (r != 0) {
      printf("clock_gettime64 returned %ld, not 0 or ENOSYS (a swallowed SIGSYS)\n", r);
      return 1;
    }
    if (ts64.sec == 0 && ts64.nsec == 0) {
      printf("no time: monotonic clock is 0\n");
      return 1;
    }
    return 0;
#else
    printf("clock_gettime64 exists only on 32-bit ABIs\n");
    return 2;
#endif
  }
  if (argc == 2 && strcmp(argv[1], "clock_gettime64-nofallback") == 0) {
#if defined(__arm__)
    /* syscall 403 as a static glibc for Linux 5.4+ calls it (kiwix-serve armhf): no fallback, so
     * the time must come from 403 itself. Exit 0 only when CLOCK_REALTIME and CLOCK_MONOTONIC are
     * within 2 s of the 32-bit clock_gettime (263) and nsec is a valid value. */
    static const int clocks[2] = {CLOCK_REALTIME, CLOCK_MONOTONIC};
    for (int i = 0; i < 2; i++) {
      struct { int64_t sec; int64_t nsec; } ts64 = {0x5eadbeef, NSEC_PADDED(0x5eadbeef)};
      struct ts32 ref = {0, 0};
      long r = syscall(NR_CLOCK_GETTIME64, clocks[i], &ts64);
      if (r == -1 && errno == ENOSYS) {
        printf("clock_gettime64 clock %d: ENOSYS (a program with no fallback gets no time)\n", clocks[i]);
        return 38;
      }
      if (r != 0) return result(-1);
      if (syscall(NR_CLOCK_GETTIME_ARM, clocks[i], &ref) != 0) return result(-1);
      long long diff = ts64.sec - ref.sec;
      printf("clock_gettime64 clock %d: %lld.%09lld, clock_gettime %ld.%09ld\n", clocks[i],
             (long long)ts64.sec, (long long)ts64.nsec, (long)ref.sec, (long)ref.nsec);
      if (diff < -2 || diff > 2 || ts64.nsec < 0 || ts64.nsec >= 1000000000LL) return 1;
    }
    return 0;
#else
    printf("clock_gettime64 exists only on 32-bit ABIs\n");
    return 2;
#endif
  }
  if (argc == 2 && strcmp(argv[1], "futex_time64-timeout") == 0) {
#if defined(__arm__)
    /* FUTEX_WAIT with a 0.9 s timeout (64-bit timespec), 3 times, timed with the 32-bit
     * clock_gettime, so the result does not depend on clock_gettime64. The clock of a test VM can
     * step by 1 s, so one short wait cannot be timed. A wrong timespec conversion waits 0 s. */
    int word = 0;
    struct ts32 t0, t1;
    long r = 0;
    int err = 0;
    if (mono32(&t0) != 0) return result(-1);
    for (int i = 0; i < 3; i++) {
      struct { int64_t sec; int64_t nsec; } timeout = {0, NSEC_PADDED(900000000)};
      r = syscall(NR_FUTEX_TIME64, &word, 0 /* FUTEX_WAIT */, 0, &timeout, NULL, 0);
      err = errno;
      if (r != -1 || err != ETIMEDOUT) break;
    }
    if (mono32(&t1) != 0) return result(-1);
    long ms = ms_between(&t0, &t1);
    printf("futex_time64 wait 3 x 900 ms: result %ld errno %d, elapsed %ld ms\n", r, r == -1 ? err : 0, ms);
    if (r == -1 && err == ENOSYS) return 38;
    if (r != -1 || err != ETIMEDOUT) return 1;
    return (ms >= 2000 && ms <= 5000) ? 0 : 1;
#else
    printf("futex_time64 exists only on 32-bit ABIs\n");
    return 2;
#endif
  }
  if (argc == 2 && strcmp(argv[1], "clock_nanosleep_time64") == 0) {
#if defined(__arm__)
    /* The sleep of kiwix-serve armhf (static glibc for Linux 5.4+, no fallback to 265). Timed with
     * the 32-bit clock_gettime, as futex_time64-timeout. The 3rd sleep is absolute (TIMER_ABSTIME),
     * as Python and glibc sleep with a deadline. */
    struct ts32 t0, t1, now;
    long r = 0;
    int err = 0;
    if (mono32(&t0) != 0) return result(-1);
    for (int i = 0; i < 3; i++) {
      struct { int64_t sec; int64_t nsec; } req = {0, NSEC_PADDED(900000000)};
      int flags = 0;
      if (i == 2) {
        if (mono32(&now) != 0) return result(-1);
        req.sec = now.sec + (now.nsec + 900000000L) / 1000000000L;
        req.nsec = NSEC_PADDED((now.nsec + 900000000L) % 1000000000L);
        flags = TIMER_ABSTIME;
      }
      r = syscall(NR_CLOCK_NANOSLEEP_TIME64, CLOCK_MONOTONIC, flags, &req, NULL);
      err = errno;
      if (r != 0) break;
    }
    if (mono32(&t1) != 0) return result(-1);
    long ms = ms_between(&t0, &t1);
    printf("clock_nanosleep_time64 3 x 900 ms: result %ld errno %d, elapsed %ld ms\n", r, r != 0 ? err : 0, ms);
    if (r == -1 && err == ENOSYS) return 38;
    if (r != 0) return 1;
    return (ms >= 2000 && ms <= 5000) ? 0 : 1;
#else
    printf("clock_nanosleep_time64 exists only on 32-bit ABIs\n");
    return 2;
#endif
  }
  if (argc >= 4 && strcmp(argv[1], "seccomp-trap") == 0) {
    return seccomp_trap(argv[2], argv + 3);
  }
  if (argc >= 5 && strcmp(argv[1], "app-filter") == 0) {
    return app_filter(argv[2], argv[3], argv + 4);
  }
  if (argc == 2 && strcmp(argv[1], "statx") == 0) {
    unsigned char buf[256];
#if defined(__arm__)
    return result(syscall(397, AT_FDCWD, "/", 0, 0x7ff, buf));
#else
    return result(syscall(291, AT_FDCWD, "/", 0, 0x7ff, buf));
#endif
  }
  if (argc == 2 && strcmp(argv[1], "sweep") == 0) {
    return sweep();
  }
  fprintf(stderr, "usage: probe futex_time64 | futex_time64-timeout | fchmodat2 <path> | clock_gettime64 | clock_gettime64-nofallback | clock_nanosleep_time64 | seccomp-trap <n,n> <command...> | app-filter <file> <version> <command...> | statx | sweep\n");
  return 2;
}
