#!/bin/busybox sh
# =============================================================================
# guest-init.sh: /init of one kernel-matrix virtual machine (K2GO-595).
# Author    : AppDevForAll
# Copyright : Copyright (c) 2026 AppDevForAll
#
# Runs the bundle binaries on the real kernel of this VM, for each ABI in /k2go, and prints one
# line per test: K2GO-TEST|<kernel>|<abi>|<test>|PASS|FAIL|SKIP|<detail>. The last line is
# K2GO-END. run-kernel-matrix.sh builds the initramfs and reads the lines. Each test names the
# build_static.sh customization it covers. proot runs with the options of the app (PRootEngine)
# in its two modes: seccomp on, and seccomp off (its fallback, ADFA-5362). Both must pass.
# =============================================================================
/bin/busybox --install -s /bin
mount -t proc proc /proc
mount -t sysfs sys /sys
mount -t devtmpfs dev /dev 2>/dev/null
mount -t tmpfs tmp /tmp
# A kernel with no devtmpfs (the AOSP emulator kernels: on Android, ueventd makes the nodes) gives
# an empty /dev. bionic arc4random then aborts: getrandom has no entropy yet in a new VM, and the
# fallback /dev/urandom is missing. Make the nodes that ueventd makes on a phone.
[ -c /dev/urandom ] || {
    mknod -m 666 /dev/null c 1 3; mknod -m 666 /dev/zero c 1 5; mknod -m 666 /dev/random c 1 8
    mknod -m 666 /dev/urandom c 1 9; mknod -m 666 /dev/tty c 5 0; mknod -m 600 /dev/console c 5 1
} 2>/dev/null

KNAME="$(sed -n 's/.*k2go\.kernel=\([^ ]*\).*/\1/p' /proc/cmdline)"
REL="$(uname -r)"
# 3.16 -> 3016, 4.4 -> 4004, 6.12 -> 6012
KV="$(echo "$REL" | awk -F'[.-]' '{print $1 * 1000 + $2}')"
# The VM has no real-time clock: its time starts at 0 (1970-01-01) and moves in 1 s steps.
# gzip refuses a file time of 0 (warning, exit 2), so a tar made in the first second failed
# gzip-tar-roundtrip (Bins run 6, 4.4). Set a fixed date before the tests.
BOOT_CLOCK="$(date +%s)"
date -s "2026-01-01 00:00:00" >/dev/null 2>&1
echo "K2GO-KERNEL|$KNAME|$REL|$(uname -m)|clock at boot $BOOT_CLOCK, set to $(date +%s)"

say() { echo "K2GO-TEST|$KNAME|$1|$2|$3|$4"; }
check() { # abi test detail-on-fail command...
    local abi="$1" t="$2" d="$3"; shift 3
    if "$@" >/tmp/out 2>&1; then say "$abi" "$t" PASS ""; else say "$abi" "$t" FAIL "$d: $(head -c 200 /tmp/out | tr '\n|' '  ')"; fi
}
# A proot test, in the two modes of the app (ADFA-5362, PRootEngine + SeccompFailure):
# 1. Seccomp on (<abi>): the app starts proot so. When proot aborts with one of its seccomp
#    markers, the app falls back to mode 2 for the next launches, and the box runs slower. That
#    abort is a FAIL: the fallback hid a proot bug on Linux older than 4.8 (K2GO-617).
# 2. Seccomp off (<abi>-nosec, PROOT_NO_SECCOMP=1): the fallback of the app. Phones with a vendor
#    kernel can still need it, so it must also pass. Its result lines say "seccomp off".
# The markers come from SeccompFailure.java (run-kernel-matrix.sh writes them to
# /k2go/seccomp-markers).
SECCOMP_NOTE="seccomp off: the app fallback (ADFA-5362)"
seccomp_abort() {
    grep -q -F -f /k2go/seccomp-markers /tmp/pout
}
ptest_mode() { # abi test detail-on-fail command... (the command prints its failure detail)
    local abi="$1" t="$2" d="$3" note=""; shift 3
    [ -n "$PROOT_NO_SECCOMP" ] && note="$SECCOMP_NOTE"
    if "$@" >/tmp/pout 2>&1; then say "$abi" "$t" PASS "$note"; return; fi
    if [ -z "$PROOT_NO_SECCOMP" ] && seccomp_abort; then
        say "$abi" "$t" FAIL "$d: proot aborted with seccomp on, so the app falls back to seccomp off: $(grep -m 1 -F -f /k2go/seccomp-markers /tmp/pout | head -c 80 | tr '\n|' '  ')"
        return
    fi
    say "$abi" "$t" FAIL "$d: $(head -c 200 /tmp/pout | tr '\n|' '  ')${note:+ ($note)}"
}
ptest() { # abi test detail-on-fail command...
    local abi="$1"; shift
    ptest_mode "$abi" "$@"
    (export PROOT_NO_SECCOMP=1; ptest_mode "$abi-nosec" "$@")
}

# The app filter of Android 8 to 10 (K2GO-595): bionic seccomp_policy.cpp with the syscall lists
# of app-filters.txt (8.0 has the same lists as 8.1). Android puts it on the app process, so the
# app-side programs (tar, gzip, xz, rsync) and proot run under it. A syscall that is not on the
# list gets SIGSYS: on the app side that kills the program; in proot, proot must turn it into
# ENOSYS, so the program uses its fallback (statx, rseq, clone3, the 32-bit time64 calls).
# Android 11 and later do not trap these calls.
APPF=/k2go/app-filters.txt
APP_FILTER_VERSIONS="8.1 9 10"
app_filter_tests() { # abi probe app-side-bundle-dir (empty: no app-side tests) rootfs
    local abi="$1" P="$2" AB="$3" R="$4" v t b rc af
    if ! "$P" app-filter "$APPF" 10 /bin/busybox true >/tmp/out 2>&1; then
        if [ "$KV" -lt 3019 ]; then
            # arm64 has seccomp filters since Linux 3.19; an Android 8 phone always has them.
            for v in $APP_FILTER_VERSIONS; do
                say "$abi" "app$v-filter" SKIP "this kernel cannot install a seccomp filter: $(head -c 80 /tmp/out | tr '\n|' '  ')"
            done
        else
            say "$abi" app-filter FAIL "the probe could not install the app filter: $(head -c 120 /tmp/out | tr '\n|' '  ')"
        fi
        return
    fi
    for v in $APP_FILTER_VERSIONS; do
        af="$P app-filter $APPF $v"
        # The filter is on: the glibc 2.39 probe calls rseq at its start, which is not on the
        # list, so it gets SIGSYS (159 in sh) before it gets to statx.
        $af "$P" statx >/tmp/out 2>&1; rc=$?
        [ "$rc" -eq 159 ] && say "$abi" "app$v-filter" PASS "a syscall outside the list (rseq at the start of glibc) gets SIGSYS" \
            || say "$abi" "app$v-filter" FAIL "exit $rc, expected 159 (SIGSYS): $(head -c 120 /tmp/out | tr '\n|' '  ')"
        if [ -n "$AB" ]; then
            t=""
            for b in tar gzip xz proot rsync nano less; do
                $af "$AB/lib$b.so" --version >/tmp/out 2>&1 </dev/null; rc=$?
                [ "$rc" -eq 0 ] || { t="lib$b.so exit $rc: $(head -n 1 /tmp/out)"; break; }
            done
            [ -z "$t" ] && say "$abi" "app$v-start" PASS "" || say "$abi" "app$v-start" FAIL "$t"
            check "$abi" "app$v-gzip-tar" "round-trip under the app filter" sh -c "$af $AB/libtar.so -cf f$v.tar -C src . && $af $AB/libgzip.so -c f$v.tar > f$v.tgz && mkdir g$v && $af $AB/libgzip.so -dc f$v.tgz | $af $AB/libtar.so -xvf - --no-same-owner -C g$v >/dev/null && cmp src/sub/b.bin g$v/sub/b.bin && [ \"\$(readlink g$v/link)\" = a.txt ]"
            check "$abi" "app$v-xz-tar" "round-trip under the app filter" sh -c "$af $AB/libxz.so -z -c f$v.tar > f$v.txz && mkdir x$v && $af $AB/libxz.so -dc f$v.txz | $af $AB/libtar.so -xvf - --no-same-owner -C x$v >/dev/null && cmp src/sub/b.bin x$v/sub/b.bin"
            check "$abi" "app$v-rsync-copy" "copy under the app filter" sh -c "$af $AB/librsync.so -a src/ r$v/ && cmp src/sub/b.bin r$v/sub/b.bin && [ \"\$(readlink r$v/link)\" = a.txt ] && [ \"\$(stat -c %a r$v/a.txt)\" = 640 ]"
        fi
        ptest "$abi" "app$v-proot-fork" "fork in proot under the app filter" sh -c "$af $PROOT -r $R -w / /bin/busybox sh -c '/bin/busybox true & wait; echo forked' | grep -q forked"
        # Each newer syscall in a glibc 2.39 program in proot: ENOSYS or a result, never SIGSYS.
        ptest "$abi" "app$v-proot-sweep" "newer syscalls in proot under the app filter" $af $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe sweep
        case "$abi" in armeabi-v7a|arm64-lib32)
            ptest "$abi" "app$v-futex_time64-timeout" "futex_time64 timeout under the app filter" $af $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe futex_time64-timeout
            ptest "$abi" "app$v-clock_nanosleep_time64" "clock_nanosleep_time64 under the app filter" $af $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_nanosleep_time64
            ptest "$abi" "app$v-clock_gettime64-nofallback" "clock_gettime64 with no fallback under the app filter" $af $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_gettime64-nofallback
            ;;
        esac
    done
}

for abi in arm64-v8a armeabi-v7a; do
    B="/k2go/$abi"
    R="/r/$abi"
    [ -d "$B" ] || continue
    W="/tmp/w-$abi"
    mkdir -p "$W/src/sub" "/tmp/pt-$abi"
    cd "$W" || exit 1
    head -c 1000000 /dev/urandom > src/sub/b.bin
    echo hello > src/a.txt
    chmod 640 src/a.txt
    ln -s a.txt src/link
    export PROOT_LOADER="$B/libproot-loader.so" PROOT_TMP_DIR="/tmp/pt-$abi"
    # Each ABI starts with seccomp on, as a new install of the app does.
    unset PROOT_NO_SECCOMP
    # The binds matter: before Linux 3.17 there is no getrandom, and the RNG reads /dev/urandom.
    PROOT="$B/libproot.so --sysvipc -0 --link2symlink --kill-on-exit -b /dev -b /proc -b /sys"

    # Static start (K2GO-594: the NDK r30 arc4random aborted here on Linux older than 4.14).
    for b in tar gzip xz proot rsync nano less; do
        out="$("$B/lib$b.so" --version 2>&1 </dev/null)"; rc=$?
        if [ "$rc" -eq 0 ]; then say "$abi" "start-$b" PASS ""
        else say "$abi" "start-$b" FAIL "exit=$rc $(echo "$out" | head -n 1)"; fi
    done
    say "$abi" "start-aria2c" SKIP "dynamic: needs the Android linker (device check)"

    # The extraction path of the app (gzip | tar -xvf - -C, TarExtractor). The app is not root, so
    # tar does not set owners; --no-same-owner does the same here, where the VM runs as root.
    TARX="$B/libtar.so -xvf - --no-same-owner"
    check "$abi" gzip-tar-roundtrip "round-trip" sh -c "$B/libtar.so -cf a.tar -C src . && $B/libgzip.so -c a.tar > a.tgz && mkdir o1 && $B/libgzip.so -dc a.tgz | $TARX -C o1 >/dev/null && cmp src/sub/b.bin o1/sub/b.bin && [ \"\$(readlink o1/link)\" = a.txt ]"
    check "$abi" xz-tar-roundtrip "round-trip" sh -c "$B/libxz.so -z -c a.tar > a.txz && mkdir o2 && $B/libxz.so -dc a.txz | $TARX -C o2 >/dev/null && cmp src/sub/b.bin o2/sub/b.bin && [ \"\$(readlink o2/link)\" = a.txt ]"
    check "$abi" rsync-copy "copy" sh -c "$B/librsync.so -a src/ o3/ && cmp src/sub/b.bin o3/sub/b.bin && [ \"\$(readlink o3/link)\" = a.txt ] && [ \"\$(stat -c %a o3/a.txt)\" = 640 ]"

    # proot launches a program in a rootfs (static libtalloc, liblog stubs: K2GO-544).
    ptest "$abi" proot-launch "launch" sh -c "$PROOT -r $R -w / /prog --version | grep -q tar"
    # A shell in proot forks and waits: every box service does this.
    ptest "$abi" proot-fork "fork in proot" sh -c "$PROOT -r $R -w / /bin/busybox sh -c '/bin/busybox true & wait; echo forked' | grep -q forked"

    # fchmodat2 (ADFA-5334): proot translates its path like fchmodat. It does not change the call,
    # so before Linux 6.6 the kernel answers ENOSYS in proot too (glibc then uses fchmodat). With
    # 6.6 or later the call must change the file in the rootfs, not the file of the host.
    if [ "$KV" -ge 6006 ]; then want=0; else want=38; fi
    "/r/$abi/probe" fchmodat2 "$W/src/a.txt" >/tmp/out 2>&1; rc=$?
    [ "$rc" -eq "$want" ] && say "$abi" fchmodat2-native PASS "kernel result $rc as expected" \
        || say "$abi" fchmodat2-native FAIL "probe exit $rc, expected $want: $(cat /tmp/out)"
    fchmodat2_in_proot() {
        touch "$R/f" /f; chmod 600 "$R/f" /f
        $PROOT -r "$R" -w / /probe fchmodat2 /f 2>&1; rc=$?
        if [ "$rc" -ne "$want" ]; then
            echo "probe exit $rc, expected $want"; return 1
        elif [ "$rc" -eq 0 ] && { [ "$(stat -c %a "$R/f")" != 640 ] || [ "$(stat -c %a /f)" != 600 ]; }; then
            echo "path not translated: rootfs mode $(stat -c %a "$R/f"), host mode $(stat -c %a /f)"; return 1
        fi
    }
    ptest "$abi" fchmodat2-in-proot "fchmodat2" fchmodat2_in_proot
    rm -f /f

    # futex_time64 (K2GO-411): 32-bit Go needs it; proot turns it into futex before Linux 5.1.
    if [ "$abi" = armeabi-v7a ]; then
        "/r/$abi/probe" futex_time64 >/tmp/out 2>&1; rc=$?
        if [ "$KV" -ge 5001 ]; then want=0; else want=38; fi
        [ "$rc" -eq "$want" ] && say "$abi" futex_time64-native PASS "kernel result $rc as expected" \
            || say "$abi" futex_time64-native FAIL "probe exit $rc, expected $want: $(cat /tmp/out)"
        ptest "$abi" futex_time64-in-proot "probe in proot" $PROOT -r "$R" -w / /probe futex_time64
        # The wait operations of futex_time64 carry a timeout with 64-bit fields; futex reads
        # 32-bit fields, so proot must copy the timeout (a wrong copy waits 0 s).
        ptest "$abi" futex_time64-timeout-in-proot "timeout in proot" $PROOT -r "$R" -w / /probe futex_time64-timeout
        # Android 11 and later do not trap 403 and 407 in the app filter: on a kernel older than
        # 5.1, proot must translate them at sysenter (K2GO-607). A program with no fallback must
        # get the time and a real sleep on every kernel.
        # With -k, as the app starts proot: -k fakes uname(2) for the traced programs, and the
        # first version read the release in the traced child, so the filter had no 403 and 407.
        ptest "$abi" clock_nanosleep_time64-in-proot "clock_nanosleep_time64 in proot" $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_nanosleep_time64
        ptest "$abi" clock_gettime64-nofallback-in-proot "clock_gettime64 with no fallback in proot" $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_gettime64-nofallback
        # clock_gettime64 (403) with no fallback, on the kernel: a time from Linux 5.1, else ENOSYS.
        "/r/$abi/probe" clock_gettime64-nofallback >/tmp/out 2>&1; rc=$?
        if [ "$KV" -ge 5001 ]; then want=0; else want=38; fi
        [ "$rc" -eq "$want" ] && say "$abi" clock_gettime64-nofallback-native PASS "kernel result $rc as expected" \
            || say "$abi" clock_gettime64-nofallback-native FAIL "probe exit $rc, expected $want: $(cat /tmp/out)"
        # clock_nanosleep_time64 (407) on the kernel: it sleeps from Linux 5.1, else ENOSYS.
        "/r/$abi/probe" clock_nanosleep_time64 >/tmp/out 2>&1; rc=$?
        if [ "$KV" -ge 5001 ]; then want=0; else want=38; fi
        [ "$rc" -eq "$want" ] && say "$abi" clock_nanosleep_time64-native PASS "kernel result $rc as expected" \
            || say "$abi" clock_nanosleep_time64-native FAIL "probe exit $rc, expected $want: $(cat /tmp/out)"
        # The Android 8 to 10 app filter (K2GO-597): proot and the box inherit a filter that traps
        # clock_gettime64 (403), futex_time64 (422) and the proot avoider (222). For 403, proot
        # writes the time itself (K2GO-607); it must not swallow the SIGSYS as a syscall that it voided (the fault showed on kernels older than 4.8: 3.18 on a phone,
        # 4.4 here). For 422, proot must run futex in its place (32-bit Go programs crashed).
        if "/r/$abi/probe" seccomp-trap 403 /bin/busybox true >/tmp/out 2>&1; then
            ptest "$abi" clock_gettime64-app-filter "clock_gettime64 under the app filter" \
                "/r/$abi/probe" seccomp-trap 222,403 $PROOT -r "$R" -w / /probe clock_gettime64
            ptest "$abi" futex_time64-app-filter "futex_time64 under the app filter" \
                "/r/$abi/probe" seccomp-trap 222,403,422 $PROOT -r "$R" -w / /probe futex_time64
            ptest "$abi" futex_time64-timeout-app-filter "futex_time64 timeout under the app filter" \
                "/r/$abi/probe" seccomp-trap 222,403,422 $PROOT -r "$R" -w / /probe futex_time64-timeout
            # For 407, proot must run clock_nanosleep in its place: a static glibc for Linux 5.4+
            # (kiwix-serve armhf) has no fallback, and a sleep that got ENOSYS made it spin.
            ptest "$abi" clock_nanosleep_time64-app-filter "clock_nanosleep_time64 under the app filter" \
                "/r/$abi/probe" seccomp-trap 222,403,407,422 $PROOT -r "$R" -w / /probe clock_nanosleep_time64
            # A program with no fallback (static glibc for Linux 5.4+) must get the time from 403.
            ptest "$abi" clock_gettime64-nofallback-app-filter "clock_gettime64 with no fallback under the app filter" \
                "/r/$abi/probe" seccomp-trap 222,403,407,422 $PROOT -r "$R" -w / /probe clock_gettime64-nofallback
        elif [ "$KV" -lt 3019 ]; then
            # arm64 has seccomp filters since Linux 3.19; an Android 8 phone always has them.
            for t in clock_gettime64-app-filter futex_time64-app-filter futex_time64-timeout-app-filter clock_nanosleep_time64-app-filter clock_gettime64-nofallback-app-filter; do
                say "$abi" "$t" SKIP "this kernel cannot install a seccomp filter: $(head -c 80 /tmp/out | tr '\n|' '  ')"
                say "$abi-nosec" "$t" SKIP "this kernel cannot install a seccomp filter"
            done
        else
            say "$abi" clock_gettime64-app-filter FAIL "the probe could not install the filter: $(head -c 80 /tmp/out | tr '\n|' '  ')"
        fi
    fi

    # PTRACE_O_EXITKILL (K2GO-544, K2GO-550): a daemon in proot dies when proot is SIGKILLed.
    # Every kernel here is 3.8 or newer, so proot must ask for it.
    proot_exitkill() {
        rm -f "$R/d.pid"
        $PROOT -r "$R" -w / /bin/busybox sh -c \
            "/bin/busybox setsid /bin/busybox sh -c 'echo \$\$ > /d.pid; exec /bin/busybox sleep 300' & exec /bin/busybox sleep 300" \
            >/tmp/ek.log 2>&1 &
        p=$!
        i=0; while [ ! -s "$R/d.pid" ] && [ "$i" -lt 200 ]; do sleep 0.1; i=$((i + 1)); done
        dpid="$(cat "$R/d.pid" 2>/dev/null)"
        if [ -z "$dpid" ] || [ ! -d "/proc/$dpid" ]; then
            kill -9 "$p" 2>/dev/null
            echo "the daemon did not start: $(tail -n 3 /tmp/ek.log)"
            return 1
        fi
        kill -9 "$p"
        # The emulated CPU is slow: give the kernel up to 5 s to kill the tracee. Gone or zombie = dead.
        i=0; while [ "$i" -lt 50 ]; do
            st="$(sed -n 's/^State:[[:space:]]*//p' "/proc/$dpid/status" 2>/dev/null)"
            case "$st" in ""|Z*) return 0 ;; esac
            sleep 0.1; i=$((i + 1))
        done
        kill -9 "$dpid"
        echo "daemon $dpid survived proot (State $st)"
        return 1
    }
    ptest "$abi" proot-exitkill "exitkill" proot_exitkill
    app_filter_tests "$abi" "$R/probe" "$B" "$R"
    cd /
done

# A 32-bit library on the arm64 app (K2GO-571): the arm64 proot runs the 32-bit programs with its
# 32-bit loader. The app filter of Android 8 to 10 has a 32-bit part, so the same futex_time64
# tests apply. On arm64 Linux older than 3.19, proot cannot change the syscall number of a 32-bit
# program and uses its chained-syscall workaround (K2GO-617: build_static.sh step 10).
B=/k2go/arm64-v8a
R=/r/armeabi-v7a
# ptest runs each test in both modes (arm64-lib32 and arm64-lib32-nosec).
if [ -f "$B/libproot-loader32.so" ] && [ -d "$R" ]; then
    abi=arm64-lib32
    mkdir -p "/tmp/pt-$abi"
    export PROOT_LOADER="$B/libproot-loader.so" PROOT_LOADER_32="$B/libproot-loader32.so" PROOT_TMP_DIR="/tmp/pt-$abi"
    unset PROOT_NO_SECCOMP
    PROOT="$B/libproot.so --sysvipc -0 --link2symlink --kill-on-exit -b /dev -b /proc -b /sys"
    ptest "$abi" proot-launch "launch" sh -c "$PROOT -r $R -w / /prog --version | grep -q tar"
    ptest "$abi" futex_time64-in-proot "probe in proot" $PROOT -r "$R" -w / /probe futex_time64
    ptest "$abi" futex_time64-timeout-in-proot "timeout in proot" $PROOT -r "$R" -w / /probe futex_time64-timeout
    ptest "$abi" clock_nanosleep_time64-in-proot "clock_nanosleep_time64 in proot" $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_nanosleep_time64
    ptest "$abi" clock_gettime64-nofallback-in-proot "clock_gettime64 with no fallback in proot" $PROOT -k 6.17.0-PRoot-IIAB -r "$R" -w / /probe clock_gettime64-nofallback
    if /r/arm64-v8a/probe seccomp-trap 403 /bin/busybox true >/tmp/out 2>&1; then
        ptest "$abi" clock_gettime64-app-filter "clock_gettime64 under the app filter" \
            /r/arm64-v8a/probe seccomp-trap 222,403 $PROOT -r "$R" -w / /probe clock_gettime64
        ptest "$abi" futex_time64-app-filter "futex_time64 under the app filter" \
            /r/arm64-v8a/probe seccomp-trap 222,403,422 $PROOT -r "$R" -w / /probe futex_time64
        ptest "$abi" futex_time64-timeout-app-filter "futex_time64 timeout under the app filter" \
            /r/arm64-v8a/probe seccomp-trap 222,403,422 $PROOT -r "$R" -w / /probe futex_time64-timeout
        ptest "$abi" clock_nanosleep_time64-app-filter "clock_nanosleep_time64 under the app filter" \
            /r/arm64-v8a/probe seccomp-trap 222,403,407,422 $PROOT -r "$R" -w / /probe clock_nanosleep_time64
        ptest "$abi" clock_gettime64-nofallback-app-filter "clock_gettime64 with no fallback under the app filter" \
            /r/arm64-v8a/probe seccomp-trap 222,403,407,422 $PROOT -r "$R" -w / /probe clock_gettime64-nofallback
    elif [ "$KV" -lt 3019 ]; then
        for t in clock_gettime64-app-filter futex_time64-app-filter futex_time64-timeout-app-filter clock_nanosleep_time64-app-filter clock_gettime64-nofallback-app-filter; do
            say "$abi" "$t" SKIP "this kernel cannot install a seccomp filter: $(head -c 80 /tmp/out | tr '\n|' '  ')"
            say "$abi-nosec" "$t" SKIP "this kernel cannot install a seccomp filter"
        done
    else
        say "$abi" clock_gettime64-app-filter FAIL "the probe could not install the filter: $(head -c 80 /tmp/out | tr '\n|' '  ')"
    fi
    app_filter_tests "$abi" "$R/probe" "" "$R"
fi

echo "K2GO-END|$KNAME"
poweroff -f
