#!/bin/bash
# -----------------------------------------------------------------------------
# Static Builder for Android (Multi-Architecture)
# Compiles self-contained static binaries for PRoot, Aria2c, Tar, Gzip, XZ, Rsync, Nano, and Less
# -----------------------------------------------------------------------------
set -e
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"   # K2GO-548: sibling scripts, before any cd

# ==========================================
# 1. PARSE COMMAND LINE FLAGS
# ==========================================
REBUILD_PROOT=0
REBUILD_ARIA2=0
REBUILD_TAR=0
REBUILD_GZIP=0
REBUILD_RSYNC=0
REBUILD_XZ=0
REBUILD_NANO=0
REBUILD_LESS=0

# Default directories
BUILD_DIR="$(pwd)"
OUTPUT_DIR="$(pwd)/dist"

# Which Android ABI(s) to build. "all" = both (release default); set to a single
# Android arch (arm64-v8a | armeabi-v7a) with --arch to halve build time while testing
# (e.g. a device-only proot check needs only arm64-v8a). Names match smoke-native-binaries.sh.
ARCH_FILTER="all"

# Function to create the sidecar metadata file
write_meta() {
    local bin_path="$1"
    local version="$2"
    local build_date="$(date -u +'%Y-%m-%dT%H:%M:%SZ')"
    echo "VERSION=\"$version\"" > "${bin_path}.meta"
    echo "BUILD_DATE=\"$build_date\"" >> "${bin_path}.meta"
}

while [[ "$#" -gt 0 ]]; do
    case $1 in
        --rebuild-all)
            REBUILD_PROOT=1
            REBUILD_ARIA2=1
            REBUILD_TAR=1
            REBUILD_GZIP=1
            REBUILD_RSYNC=1
            REBUILD_XZ=1
            REBUILD_NANO=1
            REBUILD_LESS=1
            shift
            ;;
        --rebuild-proot) REBUILD_PROOT=1; shift ;;
        --rebuild-aria2) REBUILD_ARIA2=1; shift ;;
        --rebuild-tar)   REBUILD_TAR=1; shift ;;
        --rebuild-gzip)  REBUILD_GZIP=1; shift ;;
        --rebuild-rsync) REBUILD_RSYNC=1; shift ;;
        --rebuild-xz)    REBUILD_XZ=1; shift ;;
        --rebuild-nano)  REBUILD_NANO=1; shift ;;
        --rebuild-less)  REBUILD_LESS=1; shift ;;
        --build-dir)     BUILD_DIR="$2"; shift 2 ;;
        --out-dir)       OUTPUT_DIR="$2"; shift 2 ;;
        --arch)          ARCH_FILTER="$2"; shift 2 ;;
        *)
            echo "Unknown argument: $1"
            echo "Usage: $0 [--rebuild-all] [--build-dir /opt/termux-build] [--out-dir /var/www/artifacts] [--arch all|arm64-v8a|armeabi-v7a]"
            exit 1
            ;;
    esac
done

TERMUX_REPO="$BUILD_DIR/termux-packages"

echo "[1/4] Checking host dependencies..."
if ! command -v docker &> /dev/null; then 
    echo "ERROR: Docker is missing. Please install Docker to proceed."
    exit 1
fi

if ! command -v patchelf &> /dev/null; then
    sudo apt-get update
    sudo apt-get install -y patchelf binutils wget tar xz-utils
fi

echo "[2/4] Preparing termux-packages environment in $BUILD_DIR..."
mkdir -p "$BUILD_DIR"
cd "$BUILD_DIR"

# The termux-packages commit and the builder image are pinned (termux-pins.env): the newest
# termux-packages can change the NDK or a package without notice. run-docker.sh reads the image
# from TERMUX_BUILDER_IMAGE_NAME.
. "$SCRIPT_DIR/termux-pins.env"
export TERMUX_BUILDER_IMAGE_NAME="$TERMUX_BUILDER_IMAGE"
echo ">> termux-packages $TERMUX_PACKAGES_COMMIT, image $TERMUX_BUILDER_IMAGE"
# run-docker.sh reuses an existing builder container and then ignores the image pin.
# The container name and the sudo use follow the rules of run-docker.sh.
BUILDER="${CONTAINER_NAME:-termux-package-builder}"
DOCKER="docker"; [ -z "${TERMUX_DOCKER_USE_SUDO:-}" ] || DOCKER="sudo docker"
if $DOCKER container inspect "$BUILDER" >/dev/null 2>&1; then
    used="$($DOCKER container inspect -f '{{.Config.Image}}' "$BUILDER")"
    [ "$used" = "$TERMUX_BUILDER_IMAGE" ] || { echo "ERROR: container $BUILDER uses '$used', not the pinned image. Remove it: $DOCKER rm -f $BUILDER"; exit 1; }
fi
if [ ! -d "termux-packages/.git" ]; then
    git init -q termux-packages
    git -C termux-packages remote add origin https://github.com/termux/termux-packages.git
fi
# checkout -f also removes the IIAB patches of an earlier run (tracked files only).
git -C termux-packages fetch -q --depth 1 origin "$TERMUX_PACKAGES_COMMIT"
git -C termux-packages checkout -q -f --detach FETCH_HEAD
[ "$(git -C termux-packages rev-parse HEAD)" = "$TERMUX_PACKAGES_COMMIT" ] \
    || { echo "ERROR: termux-packages is not at $TERMUX_PACKAGES_COMMIT"; exit 1; }

# FIX FOR DOCKER PERMISSION DENIED:
# Docker runs as UID 1000 (builder). We must ensure these directories are writable by anyone.
echo ">> Adjusting permissions for Docker container..."
mkdir -p "$TERMUX_REPO/output" "$TERMUX_REPO/build" "$TERMUX_REPO/debs"
sudo chmod -R 777 "$TERMUX_REPO/output" "$TERMUX_REPO/build" "$TERMUX_REPO/debs"

echo "[2.5] Extracting upstream package versions for SBOM..."
cd "$TERMUX_REPO"

PROOT_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/proot/build.sh | cut -d= -f2 | tr -d '"'\''')
ARIA2_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/aria2/build.sh | cut -d= -f2 | tr -d '"'\''')
TAR_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/tar/build.sh | cut -d= -f2 | tr -d '"'\''')
GZIP_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/gzip/build.sh | cut -d= -f2 | tr -d '"'\''')
RSYNC_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/rsync/build.sh | cut -d= -f2 | tr -d '"'\''')
NANO_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/nano/build.sh | cut -d= -f2 | tr -d '"'\''')
LESS_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' packages/less/build.sh | cut -d= -f2 | tr -d '"'\''')

XZ_DIR=$(grep -lr "https://tukaani.org/xz/" packages/ | grep build.sh | head -n 1 | xargs dirname)
XZ_PKG_NAME=$(basename "$XZ_DIR")
XZ_VER=$(grep -m1 '^TERMUX_PKG_VERSION=' "$XZ_DIR/build.sh" | cut -d= -f2 | tr -d '"'\''')

echo "[3/4] Patching build scripts for static compilation..."
cd "$TERMUX_REPO"

# --- K2GO-544 and K2GO-622: download resilience (known mirrors, then the K2Go copy on R2) ---
# TERMUX_SOURCE_COPY=off: the original hosts only.
bash "$SCRIPT_DIR/patch-termux-download.sh" scripts/build/termux_download.sh "${TERMUX_SOURCE_COPY:-on}"
sudo rm -rf output/iiab-sources   # the source lists of this run only (files of the container user)

# --- NCURSES PATCH ---
# Forces ncurses to inject the database of these terminals directly into the binary
echo 'TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --with-fallbacks=xterm-256color,xterm,linux,vt100"' >> packages/ncurses/build.sh

# --- PROOT PATCH ---
# K2GO-645: Termux applies each packages/proot/*.patch before termux_step_pre_configure.
cp "$SCRIPT_DIR/proot-seccomp-low-pc.patch" packages/proot/
sed -i 's/"libtalloc"/"libtalloc-static, libtalloc"/' packages/proot/build.sh
cat << 'EOF' >> packages/proot/build.sh
termux_step_pre_configure() {
    echo ">> [IIAB] Scorched Earth for PRoot: Forcing static libtalloc and stubbing liblog..."
    # We removed the dynamic libraries to force the linker to use the .a archives
    rm -f $TERMUX_PREFIX/lib/libtalloc.so*
    rm -f $TERMUX_PREFIX/lib/libandroid-shmem.so*

    # Android NDK does not provide a static liblog.a.
    # libandroid-shmem requires __android_log_print.
    # We inject dummy stubs directly into PRoot's main C file to satisfy the static linker.
    if ! grep -q "__android_log_print" $TERMUX_PKG_SRCDIR/src/cli/cli.c; then
        cat << 'STUB' >> $TERMUX_PKG_SRCDIR/src/cli/cli.c

/* IIAB DUMMY STUBS FOR STATIC LINKING */
int __android_log_print(int prio, const char* tag, const char* fmt, ...) { return 0; }
int __android_log_vprint(int prio, const char* tag, const char* fmt, void* ap) { return 0; }
int __android_log_write(int prio, const char* tag, const char* text) { return 0; }
STUB
    fi

    # K2GO-544: talloc >= 2.5.0 calls rep_memset_explicit from Samba's lib/replace, which the static
    # libtalloc.a does not carry (link error since the 2026-10-25 scheduled build). Same body as
    # Samba's: https://gitlab.com/samba-team/samba/-/blob/master/lib/replace/replace.c
    if ! grep -q "rep_memset_explicit" $TERMUX_PKG_SRCDIR/src/cli/cli.c; then
        cat << 'STUB' >> $TERMUX_PKG_SRCDIR/src/cli/cli.c

/* IIAB: Samba lib/replace symbol needed by the static libtalloc >= 2.5.0. Weak, so a real
 * definition wins if the archive ever ships one (no duplicate symbol). */
__attribute__((weak)) void *rep_memset_explicit(void *block, int c, size_t size)
{
	void *ptr = memset(block, c, size);
	__asm__ volatile("" : : "g"(block) : "memory");
	return ptr;
}
STUB
    fi

    # K2GO-411: translate aarch32 futex_time64 (#422) -> classic futex so 32-bit Go
    # binaries run on pre-5.1 kernels (e.g. Android 4.14, where futex_time64 is
    # ENOSYS). PRoot ships utimensat_time64 (v5.3.0); this follows the same path.
    # The wait operations carry a timeout with 64-bit fields, and futex reads 32-bit
    # fields: translate_futex_time64() (step 5) copies the timeout in the 32-bit layout.
    # A plain sysnum swap made a 500 ms wait return at once (kernel matrix,
    # futex_time64-timeout).
    SYSD="$TERMUX_PKG_SRCDIR/src/syscall"
    TRD="$TERMUX_PKG_SRCDIR/src/tracee"
    # 1) abstract sysnum
    grep -q 'SYSNUM(futex_time64)' "$SYSD/sysnums.list" \
        || sed -i '/^SYSNUM(futex)$/a SYSNUM(futex_time64)' "$SYSD/sysnums.list"
    # 2) enter.c: translate PR_futex_time64 -> PR_futex at sysenter
    grep -q 'PR_futex_time64' "$SYSD/enter.c" \
        || { awk '/^\tcase PR_getcwd:/ && !p { print "\tcase PR_futex_time64:"; print "\t\tstatus = translate_futex_time64(tracee);"; print "\t\tbreak;"; print ""; p=1 } { print }' "$SYSD/enter.c" > "$SYSD/enter.c.tmp" && mv "$SYSD/enter.c.tmp" "$SYSD/enter.c"; }
    grep -q '#include "tracee/seccomp.h"' "$SYSD/enter.c" \
        || sed -i 's|^#include "tracee/mem.h"$|&\n#include "tracee/seccomp.h" /* translate_futex_time64 */|' "$SYSD/enter.c"
    # 3) ABI table: map the raw aarch32 number 422 -> PR_futex_time64 (i386 uses 422
    #    too). WITHOUT THIS the sysnum never resolves to PR_futex_time64 and the enter.c
    #    case never fires (verified on device: patch present but still ENOSYS). Anchor on
    #    the classic futex(240) entry, which only 32-bit tables have -> arm64/x86_64 skip.
    #    Mirrors the fchmodat2 [452] mapping below.
    for h in "$SYSD"/sysnums-*.h; do
        grep -q 'PR_futex_time64' "$h" && continue
        grep -q '\[ 240 \] = PR_futex,' "$h" \
            && sed -i 's/^\([[:space:]]*\)\[ 240 \] = PR_futex,/&\n\1[ 422 ] = PR_futex_time64,/' "$h"
    done
    # 4) seccomp: trap futex_time64 at sysenter so the rewrite runs in the DEFAULT
    #    seccomp-accelerated mode (proot only TRACEs a curated list; futex is not in it,
    #    so without this futex_time64 passes through untranslated unless PROOT_NO_SECCOMP).
    grep -q '{ PR_futex_time64,' "$SYSD/seccomp.c" \
        || sed -i 's/^\([[:space:]]*\){ PR_fchmodat,[[:space:]]*0 },$/&\n\1{ PR_futex_time64, 0 },/' "$SYSD/seccomp.c"
    # 5) One translation for both paths: the sysenter of step 2, and the SIGSYS of the
    #    Android 8 to 10 app filter, which can trap futex_time64 before any sysenter stop
    #    (the box Go programs crashed). The timeout copy goes below the stack pointer;
    #    both paths restore the stack pointer at the end of the syscall.
    if ! grep -q 'int translate_futex_time64' "$TRD/seccomp.c"; then
        sed -i 's|^void fix_and_restart_enosys_syscall(Tracee\* tracee);$|&\nint translate_futex_time64(Tracee *tracee);|' "$TRD/seccomp.h"
        cat << 'FUTEX64' >> "$TRD/seccomp.c"

#include <stdint.h> /* int32_t, INT32_MAX */

/* K2GO-411: futex_time64 -> futex for the 32-bit ABIs.  The wait
 * operations read SYSARG_4 as a timeout with 64-bit fields; futex(2)
 * reads 32-bit fields.  Copy the timeout in the 32-bit layout below the
 * stack pointer, which is restored at the end of the syscall.  */
int translate_futex_time64(Tracee *tracee)
{
	struct { int64_t sec; int64_t nsec; } t64;
	struct { int32_t sec; int32_t nsec; } t32;
	word_t op = peek_reg(tracee, CURRENT, SYSARG_2) & 0x7f; /* FUTEX_CMD_MASK */
	word_t timeout = peek_reg(tracee, CURRENT, SYSARG_4);
	word_t address;
	int status;

	set_sysnum(tracee, PR_futex);

	/* FUTEX_WAIT, LOCK_PI, WAIT_BITSET, WAIT_REQUEUE_PI, LOCK_PI2.  For
	 * the other operations SYSARG_4 is a number, not a pointer.  */
	if (timeout == 0 || (op != 0 && op != 6 && op != 9 && op != 11 && op != 13))
		return 0;

	status = read_data(tracee, &t64, timeout, sizeof(t64));
	if (status < 0)
		return status;

	/* A time after 2038 waits until 2038.  A value that futex(2) rejects
	 * stays invalid, so the kernel still returns EINVAL.  Only the low
	 * 32 bits of nsec count, as in the kernel for a 32-bit ABI: glibc
	 * does not set the high half (padding), so a range check made a
	 * valid timeout invalid (EINVAL at once).  */
	t32.sec  = t64.sec > INT32_MAX ? INT32_MAX : (t64.sec < INT32_MIN ? -1 : (int32_t) t64.sec);
	t32.nsec = (int32_t) (uint32_t) t64.nsec;

	address = alloc_mem(tracee, sizeof(t32));
	if (address == 0)
		return -EFAULT;
	status = write_data(tracee, address, &t32, sizeof(t32));
	if (status < 0)
		return status;
	poke_reg(tracee, SYSARG_4, address);
	return 0;
}
FUTEX64
        awk '/^\tcase PR_accept:$/ && !p { print "\tcase PR_futex_time64:"; print "\t\t/* K2GO-411: the app filter of Android 8 to 10 traps it (SIGSYS).  */"; print "\t\tret = translate_futex_time64(tracee);"; print "\t\tif (ret < 0) {"; print "\t\t\tset_result_after_seccomp(tracee, ret);"; print "\t\t\tbreak;"; print "\t\t}"; print "\t\trestart_syscall_after_seccomp(tracee);"; print "\t\tbreak;"; print ""; p=1 } { print }' "$TRD/seccomp.c" > "$TRD/seccomp.c.tmp" && mv "$TRD/seccomp.c.tmp" "$TRD/seccomp.c"
    fi
    # 6) Without the NT_ARM_SYSTEM_CALL regset (arm64 Linux older than 3.19, a phone with
    #    3.18 and a 32-bit library) proot cannot change the syscall number. It runs the original
    #    call with arguments that fail, then chains futex. The app filter traps that original
    #    futex_time64, and the SIGSYS handler took it as a new call: it wrote ENOSYS over the first
    #    argument of the chained futex (EINVAL; Forgejo crashed). The SIGSYS of that faulty call
    #    is its failure: proot swallows it, as it does for the avoider syscall.
    if ! grep -q 'K2GO-411: the SIGSYS of the faulty call' "$TRD/event.c"; then
        awk '
            /VERBOSE\(tracee, 1, "Handling syscall exit from SIGSYS"\);/ && !d {
                print "\t\t\t\t\t/* K2GO-411: the SIGSYS of the faulty call of the sysnum"
                print "\t\t\t\t\t * workaround (chain.c) is its failure, not a new call.  */"
                print "\t\t\t\t\tconst bool faulty_call = tracee->chain.sysnum_workaround_state"
                print "\t\t\t\t\t\t== SYSNUM_WORKAROUND_PROCESS_FAULTY_CALL;"
                d = 1; w = 1
            }
            { print }
            w && /tracee->restore_sysarg1_after_sigsys = true;/ {
                print "\t\t\t\t\tif (faulty_call)"
                print "\t\t\t\t\t\ttracee->skip_next_seccomp_signal = true;"
                w = 0
            }' "$TRD/event.c" > "$TRD/event.c.tmp" && mv "$TRD/event.c.tmp" "$TRD/event.c"
    fi
    # guards
    grep -q 'SYSNUM(futex_time64)' "$SYSD/sysnums.list" || { echo "!! [IIAB] sysnums.list anchor 'SYSNUM(futex)' not found"; exit 1; }
    grep -q 'case PR_futex_time64:' "$SYSD/enter.c"     || { echo "!! [IIAB] enter.c anchor 'case PR_getcwd:' not found"; exit 1; }
    grep -q '\[ 422 \] = PR_futex_time64,' "$SYSD/sysnums-arm.h" || { echo "!! [IIAB] sysnums-arm.h anchor '[ 240 ] = PR_futex,' not found"; exit 1; }
    grep -q '{ PR_futex_time64,' "$SYSD/seccomp.c"      || { echo "!! [IIAB] seccomp.c anchor '{ PR_fchmodat, 0 }' not found"; exit 1; }
    grep -q 'translate_futex_time64(tracee)' "$SYSD/enter.c" || { echo "!! [IIAB] enter.c futex_time64 case not translated"; exit 1; }
    grep -q '#include "tracee/seccomp.h"' "$SYSD/enter.c" || { echo "!! [IIAB] enter.c anchor '#include \"tracee/mem.h\"' not found"; exit 1; }
    grep -q 'int translate_futex_time64(Tracee \*tracee);' "$TRD/seccomp.h" || { echo "!! [IIAB] seccomp.h anchor 'fix_and_restart_enosys_syscall' not found"; exit 1; }
    grep -q -F 'case PR_futex_time64:' "$TRD/seccomp.c" || { echo "!! [IIAB] tracee/seccomp.c anchor 'case PR_accept:' not found"; exit 1; }
    grep -q 'K2GO-411: the SIGSYS of the faulty call' "$TRD/event.c" || { echo "!! [IIAB] tracee/event.c anchor 'Handling syscall exit from SIGSYS' not found"; exit 1; }
    grep -q 'tracee->skip_next_seccomp_signal = true;' "$TRD/event.c" || { echo "!! [IIAB] tracee/event.c anchor 'restore_sysarg1_after_sigsys = true' not found"; exit 1; }

    # 7) clock_nanosleep_time64 (407) -> clock_nanosleep (265) in the SIGSYS path. The Android 8
    #    to 10 app filter traps 407, and PRoot answered ENOSYS (also the answer of a kernel older
    #    than 5.1). A static glibc built for Linux 5.4 or later (the upstream kiwix-tools armhf
    #    build) has no fallback to 265: its sleep failed at once, and its main loop made about
    #    4000 SIGSYS stops per second, so the tracer stayed at 100 % of one core and the app killed
    #    the slow box (32-bit library, Android 9, Linux 4.9). Same path as futex_time64 (step 5):
    #    the request goes in the 32-bit layout below the stack pointer.
    grep -q 'SYSNUM(clock_nanosleep_time64)' "$SYSD/sysnums.list" \
        || sed -i '/^SYSNUM(clock_nanosleep)$/a SYSNUM(clock_nanosleep_time64)' "$SYSD/sysnums.list"
    #    Anchor on the 32-bit ARM entry of clock_nanosleep (265): only sysnums-arm.h has it.
    for h in "$SYSD"/sysnums-*.h; do
        grep -q 'PR_clock_nanosleep_time64' "$h" && continue
        grep -q '\[ 265 \] = PR_clock_nanosleep,' "$h" \
            && sed -i 's/^\([[:space:]]*\)\[ 265 \] = PR_clock_nanosleep,/&\n\1[ 407 ] = PR_clock_nanosleep_time64,/' "$h"
    done
    if ! grep -q 'int translate_clock_nanosleep_time64' "$TRD/seccomp.c"; then
        sed -i 's|^int translate_futex_time64(Tracee \*tracee);$|&\nint translate_clock_nanosleep_time64(Tracee *tracee);|' "$TRD/seccomp.h"
        cat << 'NANOSLEEP64' >> "$TRD/seccomp.c"

/* clock_nanosleep_time64 -> clock_nanosleep for the 32-bit ABIs.  The
 * request (SYSARG_3) has 64-bit fields; clock_nanosleep(2) reads 32-bit
 * fields.  Copy it in the 32-bit layout below the stack pointer, which
 * is restored at the end of the syscall.  The remaining time (SYSARG_4)
 * also has 64-bit fields, and clock_nanosleep(2) would write 32-bit
 * fields there, so it becomes NULL: after a signal handler the caller
 * does not get the remaining time.  */
int translate_clock_nanosleep_time64(Tracee *tracee)
{
	struct { int64_t sec; int64_t nsec; } t64;
	struct { int32_t sec; int32_t nsec; } t32;
	word_t request = peek_reg(tracee, CURRENT, SYSARG_3);
	word_t address;
	int status;

	set_sysnum(tracee, PR_clock_nanosleep);
	poke_reg(tracee, SYSARG_4, 0);

	/* NULL: the kernel returns EFAULT.  */
	if (request == 0)
		return 0;

	status = read_data(tracee, &t64, request, sizeof(t64));
	if (status < 0)
		return status;

	/* A time after 2038 sleeps until 2038.  A value that the kernel
	 * rejects stays invalid, so it still returns EINVAL.  Only the low
	 * 32 bits of nsec count, as in the kernel for a 32-bit ABI: glibc
	 * does not set the high half (padding).  */
	t32.sec  = t64.sec > INT32_MAX ? INT32_MAX : (t64.sec < INT32_MIN ? -1 : (int32_t) t64.sec);
	t32.nsec = (int32_t) (uint32_t) t64.nsec;

	address = alloc_mem(tracee, sizeof(t32));
	if (address == 0)
		return -EFAULT;
	status = write_data(tracee, address, &t32, sizeof(t32));
	if (status < 0)
		return status;
	poke_reg(tracee, SYSARG_3, address);
	return 0;
}
NANOSLEEP64
        awk '/^\tcase PR_accept:$/ && !p { print "\tcase PR_clock_nanosleep_time64:"; print "\t\t/* The app filter of Android 8 to 10 traps it (SIGSYS).  */"; print "\t\tret = translate_clock_nanosleep_time64(tracee);"; print "\t\tif (ret < 0) {"; print "\t\t\tset_result_after_seccomp(tracee, ret);"; print "\t\t\tbreak;"; print "\t\t}"; print "\t\trestart_syscall_after_seccomp(tracee);"; print "\t\tbreak;"; print ""; p=1 } { print }' "$TRD/seccomp.c" > "$TRD/seccomp.c.tmp" && mv "$TRD/seccomp.c.tmp" "$TRD/seccomp.c"
    fi
    grep -q 'SYSNUM(clock_nanosleep_time64)' "$SYSD/sysnums.list" || { echo "!! [IIAB] sysnums.list anchor 'SYSNUM(clock_nanosleep)' not found"; exit 1; }
    grep -q '\[ 407 \] = PR_clock_nanosleep_time64,' "$SYSD/sysnums-arm.h" || { echo "!! [IIAB] sysnums-arm.h anchor '[ 265 ] = PR_clock_nanosleep,' not found"; exit 1; }
    grep -q 'int translate_clock_nanosleep_time64(Tracee \*tracee);' "$TRD/seccomp.h" || { echo "!! [IIAB] seccomp.h anchor 'translate_futex_time64' not found"; exit 1; }
    grep -q -F 'case PR_clock_nanosleep_time64:' "$TRD/seccomp.c" || { echo "!! [IIAB] tracee/seccomp.c anchor 'case PR_accept:' not found"; exit 1; }

    # 8) clock_gettime64 (403) in the SIGSYS path: PRoot reads the clock itself and writes the
    #    64-bit time. Since K2GO-597, PRoot answered ENOSYS, so a glibc with a fallback called
    #    clock_gettime (263). A static glibc built for Linux 5.4 or later (kiwix-serve armhf) has
    #    no fallback: it got no time (HTTP Date in 1970, Huawei Y9, Android 9, Linux 4.9). The
    #    system clocks are the same for PRoot and the tracee. The CPU-time clocks belong to the
    #    caller, so they still get ENOSYS (the old behavior).
    grep -q 'SYSNUM(clock_gettime64)' "$SYSD/sysnums.list" \
        || sed -i '/^SYSNUM(clock_gettime)$/a SYSNUM(clock_gettime64)' "$SYSD/sysnums.list"
    #    Anchor on the 32-bit ARM entry of clock_gettime (263): only sysnums-arm.h has it.
    for h in "$SYSD"/sysnums-*.h; do
        grep -q 'PR_clock_gettime64' "$h" && continue
        grep -q '\[ 263 \] = PR_clock_gettime,' "$h" \
            && sed -i 's/^\([[:space:]]*\)\[ 263 \] = PR_clock_gettime,/&\n\1[ 403 ] = PR_clock_gettime64,/' "$h"
    done
    if ! grep -q 'int emulate_clock_gettime64' "$TRD/seccomp.c"; then
        sed -i 's|^int translate_futex_time64(Tracee \*tracee);$|&\nint emulate_clock_gettime64(Tracee *tracee);|' "$TRD/seccomp.h"
        cat << 'GETTIME64' >> "$TRD/seccomp.c"

/* clock_gettime64 for the 32-bit ABIs, emulated: read the clock here
 * and write it with 64-bit fields at SYSARG_2.  Returns the result of
 * the syscall.  The CPU-time clocks (CLOCK_PROCESS_CPUTIME_ID,
 * CLOCK_THREAD_CPUTIME_ID and the negative per-process or per-thread
 * ids) belong to the caller, and PRoot would read its own: they get
 * ENOSYS, so a glibc with a fallback calls clock_gettime(2).  */
int emulate_clock_gettime64(Tracee *tracee)
{
	struct { int64_t sec; int64_t nsec; } t64;
	struct timespec ts;
	int clock = (int) peek_reg(tracee, CURRENT, SYSARG_1);
	word_t address = peek_reg(tracee, CURRENT, SYSARG_2);
	int status;

	if (clock < 0 || clock == CLOCK_PROCESS_CPUTIME_ID || clock == CLOCK_THREAD_CPUTIME_ID)
		return -ENOSYS;
	if (clock_gettime((clockid_t) clock, &ts) < 0)
		return -errno;
	t64.sec  = ts.tv_sec;
	t64.nsec = ts.tv_nsec;
	status = write_data(tracee, address, &t64, sizeof(t64));
	return status < 0 ? -EFAULT : 0;
}
GETTIME64
        awk '/^\tcase PR_accept:$/ && !p { print "\tcase PR_clock_gettime64:"; print "\t\t/* The app filter of Android 8 to 10 traps it (SIGSYS).  */"; print "\t\tset_result_after_seccomp(tracee, emulate_clock_gettime64(tracee));"; print "\t\tbreak;"; print ""; p=1 } { print }' "$TRD/seccomp.c" > "$TRD/seccomp.c.tmp" && mv "$TRD/seccomp.c.tmp" "$TRD/seccomp.c"
    fi
    grep -q 'SYSNUM(clock_gettime64)' "$SYSD/sysnums.list" || { echo "!! [IIAB] sysnums.list anchor 'SYSNUM(clock_gettime)' not found"; exit 1; }
    grep -q '\[ 403 \] = PR_clock_gettime64,' "$SYSD/sysnums-arm.h" || { echo "!! [IIAB] sysnums-arm.h anchor '[ 263 ] = PR_clock_gettime,' not found"; exit 1; }
    grep -q 'int emulate_clock_gettime64(Tracee \*tracee);' "$TRD/seccomp.h" || { echo "!! [IIAB] seccomp.h anchor 'translate_futex_time64' not found"; exit 1; }
    grep -q -F 'case PR_clock_gettime64:' "$TRD/seccomp.c" || { echo "!! [IIAB] tracee/seccomp.c anchor 'case PR_accept:' not found"; exit 1; }

    # 9) 403 and 407 at sysenter, on a kernel older than 5.1. Android 11 and later do not trap
    #    them in the app filter, so steps 7 and 8 do not run there: the kernel answers ENOSYS,
    #    and kiwix-serve armhf spun at 100 % of one core with no time (Q8, Android 12, 32-bit,
    #    Linux 4.14). PRoot now traps both at sysenter, as futex_time64 (K2GO-411), and uses the
    #    same functions. On Linux 5.1 or later the kernel runs them: PRoot does not change them.
    #    When the app filter traps them (Android 8 to 10), the SIGSYS path still does the work.
    if ! grep -q 'bool kernel_has_time64_syscalls' "$TRD/seccomp.c"; then
        sed -i 's|^int translate_futex_time64(Tracee \*tracee);$|&\n#include <stdbool.h>\nbool kernel_has_time64_syscalls(void);|' "$TRD/seccomp.h"
        cat << 'TIME64ENTER' >> "$TRD/seccomp.c"

#include <stdio.h>       /* sscanf(3), */
#include <sys/utsname.h> /* uname(2), */

/* Linux 5.1 added the time64 syscalls of the 32-bit ABIs.  Read the
 * release one time: it does not change while PRoot runs.  */
bool kernel_has_time64_syscalls(void)
{
	static int known = -1;
	struct utsname uts;
	int major = 0, minor = 0;

	if (known < 0) {
		if (uname(&uts) < 0)
			known = 1; /* the old behavior: the kernel answers */
		else {
			sscanf(uts.release, "%d.%d", &major, &minor);
			known = (major > 5) || (major == 5 && minor >= 1);
		}
	}
	return known == 1;
}
TIME64ENTER
    fi
    grep -q 'PR_clock_nanosleep_time64' "$SYSD/enter.c" \
        || { awk '/^\tcase PR_getcwd:/ && !p {
                print "\tcase PR_clock_nanosleep_time64:"
                print "\t\t/* K2GO-607: the kernel has no 407 before Linux 5.1.  */"
                print "\t\tif (!kernel_has_time64_syscalls())"
                print "\t\t\tstatus = translate_clock_nanosleep_time64(tracee);"
                print "\t\tbreak;"
                print ""
                print "\tcase PR_clock_gettime64:"
                print "\t\t/* K2GO-607: the kernel has no 403 before Linux 5.1.  */"
                print "\t\tif (kernel_has_time64_syscalls())"
                print "\t\t\tbreak;"
                print "\t\tstatus = emulate_clock_gettime64(tracee);"
                print "\t\tif (status < 0)"
                print "\t\t\tbreak;"
                print "\t\tpoke_reg(tracee, SYSARG_RESULT, 0);"
                print "\t\tset_sysnum(tracee, PR_void);"
                print "\t\tbreak;"
                print ""
                p=1 } { print }' "$SYSD/enter.c" > "$SYSD/enter.c.tmp" && mv "$SYSD/enter.c.tmp" "$SYSD/enter.c"; }
    #    The trace filter gets 403 and 407 only on a kernel older than 5.1, so a newer kernel
    #    has no extra stop: glibc calls 403 on every clock read when the vDSO has no 64-bit one.
    #    K2GO-645: and only when the code of the program itself makes the call (FILTER_LOW_PC,
    #    proot-seccomp-low-pc.patch). Dynamic glibc falls back to 263 and 265 on ENOSYS; only a
    #    static program built for Linux 5.1 or later (kiwix-serve armhf) has no fallback. A stop
    #    for each libc clock read cost 0.4 to 2 ms and kept PRoot at 60 to 75 % of one core
    #    (32-bit library: Galaxy S7 Linux 3.18, Q8 Linux 4.14).
    grep -q 'FILTER_LOW_PC' "$SYSD/seccomp.h" || { echo "!! [IIAB] proot-seccomp-low-pc.patch not applied"; exit 1; }
    #    merge_filtered_sysnums() merges the flags of a syscall with OR: if PRoot (proot_sysnums)
    #    or an extension also traced 403 or 407, FILTER_LOW_PC would limit that trace too. Stop
    #    the build instead. (No grep -q in the pipe: with pipefail, SIGPIPE hides a match.)
    [ -d "$TERMUX_PKG_SRCDIR/src/extension" ] || { echo "!! [IIAB] src/extension not found: check the K2GO-645 trace guard"; exit 1; }
    if grep -rhE 'PR_clock_(gettime64|nanosleep_time64)' "$TERMUX_PKG_SRCDIR/src/extension" "$SYSD/seccomp.c" \
        | grep -v 'FILTER_LOW_PC' > /dev/null; then
        echo "!! [IIAB] PRoot already traces clock_gettime64 or clock_nanosleep_time64: check FILTER_LOW_PC"; exit 1
    fi
    grep -q 'K2GO-607: 403 and 407' "$SYSD/seccomp.c" \
        || { awk '/^\tstatus = set_seccomp_filters\(filtered_sysnums\);$/ && !p {
                print "\t/* K2GO-607: 403 and 407 of the 32-bit ABIs, only when the kernel"
                print "\t * has no time64 syscalls (Linux older than 5.1): see enter.c."
                print "\t * K2GO-645: only from the code of the program, not from a"
                print "\t * shared library (FILTER_LOW_PC).  */"
                print "\tif (!kernel_has_time64_syscalls()) {"
                print "\t\tstatic FilteredSysnum time64_sysnums[] = {"
                print "\t\t\t{ PR_clock_nanosleep_time64, FILTER_LOW_PC },"
                print "\t\t\t{ PR_clock_gettime64, FILTER_LOW_PC },"
                print "\t\t\tFILTERED_SYSNUM_END,"
                print "\t\t};"
                print "\t\tstatus = merge_filtered_sysnums(tracee->ctx, &filtered_sysnums, time64_sysnums);"
                print "\t\tif (status < 0)"
                print "\t\t\treturn status;"
                print "\t}"
                print ""
                p=1 } { print }' "$SYSD/seccomp.c" > "$SYSD/seccomp.c.tmp" && mv "$SYSD/seccomp.c.tmp" "$SYSD/seccomp.c"; }
    #    The marker above is the same as before K2GO-645: check the flags, not only the marker.
    for k645_sysnum in PR_clock_nanosleep_time64 PR_clock_gettime64; do
        grep -q "{ $k645_sysnum, FILTER_LOW_PC }," "$SYSD/seccomp.c" \
            || { echo "!! [IIAB] seccomp.c: $k645_sysnum is not traced with FILTER_LOW_PC"; exit 1; }
    done
    grep -q '^bool kernel_has_time64_syscalls(void);' "$SYSD/seccomp.c" \
        || sed -i 's|^#include "syscall/seccomp.h"$|&\nbool kernel_has_time64_syscalls(void); /* tracee/seccomp.c, K2GO-607 */|' "$SYSD/seccomp.c"
    #    The child builds the filter after PTRACE_TRACEME, so its uname(2) is traced, and -k
    #    (the app sets -k 6.17.0-PRoot-IIAB) makes it say 6.17: the filter then had no 403 and
    #    no 407. Read the release in the tracer, before the fork; the child keeps that value.
    grep -q 'K2GO-607: read the kernel release here' "$TRD/event.c" \
        || sed -i 's|^\tmem_prepare_before_first_execve(tracee);$|&\n\n\t/* K2GO-607: read the kernel release here, in the tracer.  The child\n\t * builds the seccomp filter after PTRACE_TRACEME: its uname(2) is\n\t * traced, and -k changes the release that it gets.  */\n\t(void) kernel_has_time64_syscalls();|' "$TRD/event.c"
    grep -q 'K2GO-607: read the kernel release here' "$TRD/event.c" || { echo "!! [IIAB] tracee/event.c anchor 'mem_prepare_before_first_execve(tracee);' not found"; exit 1; }
    grep -q 'bool kernel_has_time64_syscalls(void);' "$TRD/seccomp.h" || { echo "!! [IIAB] seccomp.h anchor 'translate_futex_time64' not found"; exit 1; }
    grep -q -F 'case PR_clock_gettime64:' "$SYSD/enter.c" || { echo "!! [IIAB] enter.c anchor 'case PR_getcwd:' not found"; exit 1; }
    grep -q 'K2GO-607: 403 and 407' "$SYSD/seccomp.c" || { echo "!! [IIAB] syscall/seccomp.c anchor 'status = set_seccomp_filters(filtered_sysnums);' not found"; exit 1; }
    grep -q '^bool kernel_has_time64_syscalls(void);' "$SYSD/seccomp.c" || { echo "!! [IIAB] syscall/seccomp.c anchor '#include \"syscall/seccomp.h\"' not found"; exit 1; }

    # 10) K2GO-617: the syscall number workaround needs its sysexit stop. An arm64 kernel older
    #     than 3.19 has no NT_ARM_SYSTEM_CALL, so PRoot cannot change the syscall number: it runs
    #     the original syscall with bad arguments and starts the new one as a chained syscall at
    #     the sysexit stop. With seccomp, PRoot can handle the sysenter at the seccomp event and
    #     restart with PTRACE_CONT. Then no sysexit stop comes, the next syscall of the tracee is
    #     read as the sysexit, PRoot writes old registers back, and the tracee gets SIGSEGV
    #     (AOSP goldfish 3.18 in QEMU, 32-bit tracee: futex_time64, clock_gettime64,
    #     clock_nanosleep_time64; the Nokia 6 has the same kernel regime). PRoot now asks for the
    #     sysexit stop and keeps the status and the stack pointer of the sysexit.
    grep -q 'K2GO-617: the chained syscall' "$SYSD/syscall.c" \
        || { awk '/^\t\t\t\trestart_current_syscall_as_chained\(tracee\);$/ && !p {
                print
                print ""
                print "\t\t\t\t/* K2GO-617: the chained syscall starts at the"
                print "\t\t\t\t * sysexit stop of this syscall, so ask for that"
                print "\t\t\t\t * stop.  With seccomp, the sysenter can come from"
                print "\t\t\t\t * the seccomp event with PTRACE_CONT: the status"
                print "\t\t\t\t * and the stack pointer were then reset above, no"
                print "\t\t\t\t * sysexit stop came, and the next syscall of the"
                print "\t\t\t\t * tracee was read as this sysexit (arm64 Linux"
                print "\t\t\t\t * older than 3.19, 32-bit tracee).  */"
                print "\t\t\t\tif (suppressed_syscall_status) {"
                print "\t\t\t\t\ttracee->status = suppressed_syscall_status;"
                print "\t\t\t\t\tpoke_reg(tracee, STACK_POINTER, peek_reg(tracee, MODIFIED, STACK_POINTER));"
                print "\t\t\t\t}"
                print "\t\t\t\ttracee->restart_how = PTRACE_SYSCALL;"
                p=1; next } { print }' "$SYSD/syscall.c" > "$SYSD/syscall.c.tmp" && mv "$SYSD/syscall.c.tmp" "$SYSD/syscall.c"; }
    grep -q 'K2GO-617: the chained syscall' "$SYSD/syscall.c" || { echo "!! [IIAB] syscall/syscall.c anchor 'restart_current_syscall_as_chained(tracee);' not found"; exit 1; }

    # 11) K2GO-617: keep the sysexit stop after a sysenter that the seccomp event handled. On a
    #     kernel older than 4.8 the seccomp stop comes before the sysenter stop, and PRoot skips
    #     that sysenter stop. An event stop between the two stages (PTRACE_EVENT_FORK of clone)
    #     then restarted the tracee with PTRACE_CONT, the sysexit of clone was lost, and the
    #     seccomp event of the next syscall failed the IS_IN_SYSENTER assertion. PRoot aborted,
    #     and the app started it again with seccomp off (3.18 and 4.4 in QEMU, Nokia 6).
    grep -q 'K2GO-617: the sysexit stop of this' "$TRD/event.c" \
        || { awk '{ print }
            prev ~ /^\t\t\t\t\ttracee->seccomp_already_handled_enter = false;$/ && /^\t\t\t\t\ttracee->restart_how = PTRACE_SYSCALL;$/ && !p {
                print ""
                print "\t\t\t\t\t/* K2GO-617: the sysexit stop of this syscall"
                print "\t\t\t\t\t * is still to come.  Without this, an event"
                print "\t\t\t\t\t * stop between the two stages (PTRACE_EVENT_FORK"
                print "\t\t\t\t\t * of clone) restarted the tracee with"
                print "\t\t\t\t\t * PTRACE_CONT, the sysexit was lost, and the"
                print "\t\t\t\t\t * seccomp event of the next syscall failed the"
                print "\t\t\t\t\t * IS_IN_SYSENTER assertion (Linux older than"
                print "\t\t\t\t\t * 4.8).  */"
                print "\t\t\t\t\ttracee->sysexit_pending = true;"
                p=1 }
            { prev = $0 }' "$TRD/event.c" > "$TRD/event.c.tmp" && mv "$TRD/event.c.tmp" "$TRD/event.c"; }
    grep -q 'K2GO-617: the sysexit stop of this' "$TRD/event.c" || { echo "!! [IIAB] tracee/event.c anchor 'seccomp_already_handled_enter = false;' not found"; exit 1; }

    # 12) K2GO-645: kompat (-k, set by the app) does not trap futex. Its futex case acts only on
    #     Linux older than 2.6.22, but the trap made each futex call of every box program a
    #     ptrace stop (WAKE: 0.1 to 0.4 ms against 0.6 us natively, 32-bit and 64-bit). Without
    #     seccomp, PRoot stops on all syscalls and the case still runs.
    sed -i '/^[[:space:]]*{ PR_futex,[[:space:]]*0 },$/d' "$TERMUX_PKG_SRCDIR/src/extension/kompat/kompat.c"
    grep -q '{ PR_futex,' "$TERMUX_PKG_SRCDIR/src/extension/kompat/kompat.c" && { echo "!! [IIAB] kompat.c still traps futex"; exit 1; }
    grep -q '^[[:space:]]*case PR_futex: {$' "$TERMUX_PKG_SRCDIR/src/extension/kompat/kompat.c" || { echo "!! [IIAB] kompat.c has no futex case: check step 12"; exit 1; }

    # --- ADFA-5334 (ADR-5334): translate fchmodat2 (452) like fchmodat, mirroring faccessat2. ---
    # glibc>=2.39 restores directory modes via fchmodat2; proot passes it through untranslated, so
    # recursive perms-preserving copies (tar -x / cp -a) fail under proot on kernel>=6.6 build hosts.
    local sysdir="$TERMUX_PKG_SRCDIR/src/syscall"
    grep -q 'SYSNUM(fchmodat2)' "$sysdir/sysnums.list" || \
        sed -i '/^SYSNUM(fchmodat)$/a SYSNUM(fchmodat2)' "$sysdir/sysnums.list"
    grep -q 'case PR_fchmodat2:' "$sysdir/enter.c" || \
        sed -i 's/^\([[:space:]]*\)case PR_fchmodat:$/\1case PR_fchmodat:\n\1case PR_fchmodat2:/' "$sysdir/enter.c"
    for h in "$sysdir"/sysnums-*.h; do
        grep -q 'PR_fchmodat2' "$h" && continue
        grep -q 'PR_faccessat2' "$h" && sed -i 's/^\([[:space:]]*\)\[ 439 \] = PR_faccessat2,/&\n\1[ 452 ] = PR_fchmodat2,/' "$h"
    done
    # proot's seccomp filter only TRACEs a curated list (proot_sysnums[]); without this,
    # 452 is never trapped on kernel>=6.6 seccomp-accelerated hosts and passes through untranslated.
    grep -q '{ PR_fchmodat2,' "$sysdir/seccomp.c" || \
        sed -i 's/^\([[:space:]]*\){ PR_fchmodat,[[:space:]]*0 },$/&\n\1{ PR_fchmodat2, 0 },/' "$sysdir/seccomp.c"

    # --- K2GO-544: PTRACE_O_EXITKILL, so no box process outlives its proot. ---
    # proot kills its tracees on exit and on catchable signals, but a SIGKILLed proot cannot. Its
    # daemonised services then run untraced (ENOSYS) and the next `pdsm start` reads them as running.
    # With EXITKILL the kernel kills every tracee when proot dies for any reason. Auto-attached
    # tracees inherit the option.
    # K2GO-550: EXITKILL needs Linux >= 3.8. An older kernel rejects it (proot exits at start) or
    # accepts it without effect, so proot asks for it only on >= 3.8, the same uname check proot
    # already does for PTRACE_EVENT_SECCOMP. This leaves the seccomp option logic as it is. Without
    # EXITKILL the app reaps the box processes that outlive proot (EnvironmentProcess).
    # https://man7.org/linux/man-pages/man2/ptrace.2.html (PTRACE_O_EXITKILL)
    local evc="$TERMUX_PKG_SRCDIR/src/tracee/event.c"
    grep -q 'kernel_supports_exitkill() ?' "$evc" || \
        sed -i 's/^\([[:space:]]*\)PTRACE_O_TRACEEXIT);$/\1PTRACE_O_TRACEEXIT\t|\n\1(kernel_supports_exitkill() ? PTRACE_O_EXITKILL : 0));/' "$evc"
    grep -q 'static bool kernel_supports_exitkill' "$evc" || \
        sed -i 's|^#include "compat.h"$|&\n#ifndef PTRACE_O_EXITKILL\n#define PTRACE_O_EXITKILL 0x00100000 /* K2GO-544 */\n#endif\n\n/* K2GO-550: PTRACE_O_EXITKILL needs Linux >= 3.8. */\nstatic bool kernel_supports_exitkill(void)\n{\n\tstruct utsname uts;\n\tint major = 0, minor = 0;\n\n\tif (uname(\&uts) < 0)\n\t\treturn true;\n\tsscanf(uts.release, "%d.%d", \&major, \&minor);\n\treturn (major > 3) \|\| (major == 3 \&\& minor >= 8);\n}|' "$evc"
    grep -q 'kernel_supports_exitkill() ?' "$evc"         || { echo "!! [IIAB] event.c anchor 'PTRACE_O_TRACEEXIT);' not found"; exit 1; }
    grep -q 'static bool kernel_supports_exitkill' "$evc" || { echo "!! [IIAB] event.c anchor '#include \"compat.h\"' not found"; exit 1; }

    # --- K2GO-597: a SIGSYS is "ours" only when PRoot itself voided the syscall. ---
    # PRoot reads an unknown syscall number as PR_void, the same value as a syscall that it voided.
    # The Android 8 to 10 app seccomp filter traps clock_gettime64 (403 on ARM), which PRoot does not
    # know, so PRoot swallowed that SIGSYS and wrote no result: glibc got no -ENOSYS, did not fall back
    # to clock_gettime, and node aborted in the 32-bit box. Read the raw number that set_sysnum(PR_void)
    # writes (SYSCALL_AVOIDER). The (int) casts match the si_syscall check, also for 32-bit on 64-bit.
    grep -q '(int) peek_reg(tracee, CURRENT, SYSARG_NUM) == (int) SYSCALL_AVOIDER' "$evc" || \
        sed -i 's/(get_sysnum(tracee, CURRENT) == PR_void);$/((int) peek_reg(tracee, CURRENT, SYSARG_NUM) == (int) SYSCALL_AVOIDER);/' "$evc"
    grep -q '(int) peek_reg(tracee, CURRENT, SYSARG_NUM) == (int) SYSCALL_AVOIDER' "$evc" || { echo "!! [IIAB] event.c anchor 'get_sysnum(tracee, CURRENT) == PR_void' not found"; exit 1; }

    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"
    CFLAGS+=" -static"
}
EOF

# --- ARIA2 PATCH ---
# NOTE: aria2c is intentionally NOT made fully static. A static aria2c cannot
# resolve DNS off Android (bionic's resolver needs netd; --async-dns is absent
# since it is built --without-libcares), and it works dynamic on-device where
# bionic is always present. Only xz gets -all-static (see its block). See README.
sed -i 's/TERMUX_PKG_DEPENDS="/TERMUX_PKG_DEPENDS="openssl-static, zlib-static, /' packages/aria2/build.sh
cat << 'EOF' >> packages/aria2/build.sh
termux_step_pre_configure() {
    echo ">> [IIAB] Compiling static libexpat from scratch..."
    local CURRENT_DIR=$(pwd)

    mkdir -p $TERMUX_PKG_TMPDIR/expat-build
    cd $TERMUX_PKG_TMPDIR/expat-build
    # K2GO-622: termux_download checks the SHA-256 and has the K2Go copy as a fallback.
    termux_download https://github.com/libexpat/libexpat/releases/download/R_2_8_0/expat-2.8.0.tar.gz \
        expat-2.8.0.tar.gz c7cec5f60ea3a42e7780781c6745255c19aa3dbfeeae58646b7132f88dc24780
    tar xf expat-2.8.0.tar.gz
    cd expat-2.8.0
    ./configure --host=$TERMUX_HOST_PLATFORM --prefix=$TERMUX_PREFIX \
                --enable-static --disable-shared \
                --without-docbook --without-xmlwf --without-examples --without-tests

    make -j$(nproc) install

    cd $CURRENT_DIR

    echo ">> [IIAB] Injecting Static Default Provider and Lobotomizing Legacy crash..."
    # 1. We inject the static OpenSSL function into C++ so that it doesn't try to load default.so
    sed -i 's|defProv_ = OSSL_PROVIDER_load(NULL, "default");|extern "C" OSSL_provider_init_fn ossl_default_provider_init;\n    OSSL_PROVIDER_add_builtin(NULL, "default", ossl_default_provider_init);\n    defProv_ = OSSL_PROVIDER_load(NULL, "default");|g' $TERMUX_PKG_SRCDIR/src/Platform.cc

    # 2. We ignore the failures of the legacy provider (not needed for modern certificates)
    sed -i 's/throw DL_ABORT_EX("OSSL_PROVIDER_load.*//g' $TERMUX_PKG_SRCDIR/src/Platform.cc

    echo ">> [IIAB] Scorched Earth Tactic (Preserving Expat)..."
    rm -f $TERMUX_PREFIX/lib/libssl.so*
    rm -f $TERMUX_PREFIX/lib/libcrypto.so*
    rm -f $TERMUX_PREFIX/lib/libz.so*
    rm -f $TERMUX_PREFIX/lib/libexpat.so*

    # === TRIPLE INJECTION FOR STATIC C++ ===
    export CXX="$CXX -static-libstdc++"
    CXXFLAGS+=" -static-libstdc++"
    LDFLAGS+=" -static-libstdc++"

    export PKG_CONFIG="pkg-config --static"
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --enable-static --disable-shared"
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --without-libxml2 --with-libexpat"
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --without-libcares --without-sqlite3"
}
EOF

# --- TAR PATCH ---
sed -i -E 's/libandroid-glob/libandroid-glob-static, libandroid-glob/g' packages/tar/build.sh
sed -i -E 's/libiconv/libiconv-static, libiconv/g' packages/tar/build.sh
cat << 'EOF' >> packages/tar/build.sh
termux_step_pre_configure() {
    echo ">> Applying Static flags for GNU Tar..."
    rm -f $TERMUX_PREFIX/lib/libandroid-glob.so*
    rm -f $TERMUX_PREFIX/lib/libiconv.so*

    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections -Wl,--allow-multiple-definition"
    CFLAGS+=" -Wno-error=implicit-function-declaration -Dlchmod=chmod"
    export gl_cv_func_lchown_works=yes
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --disable-year2038"

    # fix-linking-to-iconv.patch edits src/Makefile.am, so Makefile.in must be
    # regenerated. Upstream's tar/build.sh does this in its own pre_configure; this
    # override REPLACES that function (Bash: last definition wins), so redo it here
    # as the LAST statement. Without it, make falls back to maintainer-mode
    # 'automake-1.16', absent in the ubuntu:26.04 builder image (Automake 1.17).
    # Safe for static binaries: -static flags above are applied later by
    # ./configure; autoreconf only regenerates the build system.
    autoreconf -fi
}
EOF

# --- GZIP PATCH ---
cat << 'EOF' >> packages/gzip/build.sh
termux_step_pre_configure() {
    echo ">> Applying Static flags for GNU Gzip..."
    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"
    export ac_cv_func_qsort_r=no
    export gl_cv_func_qsort_r=no
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --disable-year2038"
}
EOF

# --- XZ-UTILS PATCH ---
XZ_DIR=$(grep -lr "https://tukaani.org/xz/" packages/ | grep build.sh | head -n 1 | xargs dirname)
if [ -z "$XZ_DIR" ]; then echo ">> ERROR: Could not locate xz-utils in packages directory!"; exit 1; fi
XZ_PKG_NAME=$(basename "$XZ_DIR")

sed -i 's/--disable-static//g' "$XZ_DIR/build.sh" || true
cat << 'EOF' >> "$XZ_DIR/build.sh"
termux_step_pre_configure() {
    echo ">> Applying Static flags for XZ Utils..."
    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --enable-static --disable-shared --disable-year2038"
}
termux_step_make() {
    # -all-static is a libtool-ONLY link flag; it must NOT be in configure-time
    # LDFLAGS (configure's raw-clang test rejects it -> "cannot create
    # executables"). Inject it at link time only (compile steps ignore LDFLAGS).
    # xz links liblzma via libtool, which swallows a plain -static; -all-static
    # forces a FULLY static executable. (aria2c is intentionally left dynamic:
    # its bionic DNS resolver needs Android netd, so a static aria2c cannot
    # resolve off-device; dynamic works on-device where bionic is always present.)
    make -j"$(nproc)" LDFLAGS="$LDFLAGS -all-static"
}
termux_step_post_massage() {
    echo ">> Bypassing SOVERSION guard..."
    TERMUX_PKG_SOVERSION=""
}
EOF

# --- RSYNC PATCH ---
cat << 'EOF' >> packages/rsync/build.sh
termux_step_pre_configure() {
    echo ">> Applying Static flags for Rsync..."
    mkdir -p $TERMUX_PREFIX/lib/hidden_so
    mv $TERMUX_PREFIX/lib/libpopt.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true
    mv $TERMUX_PREFIX/lib/libiconv.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true

    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"
    # K2GO-414: rsync's configure enables IDN by default and needs libidn2 (idn2_lookup_ul),
    # which this static build does not provide -> configure aborts. IDN (internationalized
    # hostnames) is not needed for K2Go's local-IP clone/sync, so disable it (rsync's own
    # configure error recommends --disable-idn).
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --disable-lz4 --disable-zstd --disable-xxhash --disable-openssl --disable-idn --disable-year2038"

    export ac_cv_func_lchmod=no
    export ac_cv_func_lutimes=no
}
termux_step_post_make() {
    mv $TERMUX_PREFIX/lib/hidden_so/* $TERMUX_PREFIX/lib/ 2>/dev/null || true
    rmdir $TERMUX_PREFIX/lib/hidden_so 2>/dev/null || true
}
EOF

# --- NANO PATCH ---
cat << 'EOF' >> packages/nano/build.sh
termux_step_pre_configure() {
    echo ">> Applying Static flags for Nano..."
    mkdir -p $TERMUX_PREFIX/lib/hidden_so
    mv $TERMUX_PREFIX/lib/libncurses*.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true
    mv $TERMUX_PREFIX/lib/libtinfo*.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true

    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"
    TERMUX_PKG_EXTRA_CONFIGURE_ARGS+=" --disable-year2038"
}
termux_step_post_make() {
    mv $TERMUX_PREFIX/lib/hidden_so/* $TERMUX_PREFIX/lib/ 2>/dev/null || true
    rmdir $TERMUX_PREFIX/lib/hidden_so 2>/dev/null || true
}
EOF

# --- LESS PATCH ---
cat << 'EOF' >> packages/less/build.sh
termux_step_pre_configure() {
    echo ">> Applying Static flags for Less..."
    mkdir -p $TERMUX_PREFIX/lib/hidden_so
    mv $TERMUX_PREFIX/lib/libncurses*.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true
    mv $TERMUX_PREFIX/lib/libtinfo*.so* $TERMUX_PREFIX/lib/hidden_so/ 2>/dev/null || true

    LDFLAGS+=" -static -ffunction-sections -fdata-sections -Wl,--gc-sections"

    # Upstream less/build.sh regenerates the build system here; this override
    # replaces that function, so redo it (last statement). Same automake-1.16 vs
    # ubuntu:26.04 reasoning as tar. Does not affect static linking.
    autoreconf -fi
}
termux_step_post_make() {
    mv $TERMUX_PREFIX/lib/hidden_so/* $TERMUX_PREFIX/lib/ 2>/dev/null || true
    rmdir $TERMUX_PREFIX/lib/hidden_so 2>/dev/null || true
}
EOF

# Define target architectures: "Termux_Arch:Android_Arch"
ALL_ARCHS=("aarch64:arm64-v8a" "arm:armeabi-v7a")
ARCHS=()
for mapping in "${ALL_ARCHS[@]}"; do
    if [ "$ARCH_FILTER" = "all" ] || [ "$ARCH_FILTER" = "${mapping##*:}" ]; then
        ARCHS+=("$mapping")
    fi
done
if [ "${#ARCHS[@]}" -eq 0 ]; then
    echo "ERROR: --arch '$ARCH_FILTER' matched no architecture. Use: all | arm64-v8a | armeabi-v7a"
    exit 1
fi
echo ">> Building architectures: ${ARCHS[*]##*:}"

# --- NDK libc.a: arc4random and rename that work on old kernels (Linux 3.10 to 4.13) ---
# Before the first build-package.sh, so every static link takes it. See ndk-static-libc.sh.
mkdir -p "$TERMUX_REPO/iiab-ndk"
cp "$SCRIPT_DIR/ndk-static-libc.sh" "$SCRIPT_DIR/static-arc4random.c" "$SCRIPT_DIR/static-rename.c" "$TERMUX_REPO/iiab-ndk/"
# The container cannot write to the NDK (AppArmor), so the host copies the changed libc.a in.
NDK_LIBC="output/iiab-ndk-libc"
./scripts/run-docker.sh bash ./iiab-ndk/ndk-static-libc.sh build "$NDK_LIBC"
while read -r file target; do
    $DOCKER cp "$TERMUX_REPO/$NDK_LIBC/$file" "$BUILDER:$target"
done < "$TERMUX_REPO/$NDK_LIBC/install.list"
./scripts/run-docker.sh bash ./iiab-ndk/ndk-static-libc.sh check
./scripts/run-docker.sh rm -rf "$NDK_LIBC"

echo "[4/4] Starting compilation process..."
for mapping in "${ARCHS[@]}"; do
    TERMUX_ARCH="${mapping%%:*}"
    ANDROID_ARCH="${mapping##*:}"
    OUT_DIR="$OUTPUT_DIR/jniLibs/$ANDROID_ARCH"
    mkdir -p "$OUT_DIR"

    echo "==================================================================="
    echo "BUILDING STATIC BINARIES FOR: $ANDROID_ARCH ($TERMUX_ARCH)"
    echo "==================================================================="

    # 1. COMPILE PROOT
    if [ -f "$OUT_DIR/libproot.so" ] && [ "$REBUILD_PROOT" -eq 0 ]; then
        echo ">> libproot.so already exists. Skipping."
    else
        echo ">> Building PRoot..."
        FORCE_FLAG=$([ "$REBUILD_PROOT" -eq 1 ] && echo "-f" || echo "")

        # --- REBUILD MISSING LIBRARY BEFORE PROOT ---
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" libandroid-shmem
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" proot

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_proot"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"
        if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/proot_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz

        cp data/data/com.termux/files/usr/bin/proot "$OUT_DIR/libproot.so"
        write_meta "$OUT_DIR/libproot.so" "$PROOT_VER"

        cp data/data/com.termux/files/usr/libexec/proot/loader "$OUT_DIR/libproot-loader.so"
        write_meta "$OUT_DIR/libproot-loader.so" "$PROOT_VER"

        if [ -f data/data/com.termux/files/usr/libexec/proot/loader32 ]; then
            cp data/data/com.termux/files/usr/libexec/proot/loader32 "$OUT_DIR/libproot-loader32.so"
            write_meta "$OUT_DIR/libproot-loader32.so" "$PROOT_VER"
        fi
        cd "$TERMUX_REPO"
    fi

    # 2. COMPILE ARIA2
    if [ -f "$OUT_DIR/libaria2c.so" ] && [ "$REBUILD_ARIA2" -eq 0 ]; then
        echo ">> libaria2c.so already exists. Skipping."
    else
        echo ">> Building Aria2c..."
        FORCE_FLAG=$([ "$REBUILD_ARIA2" -eq 1 ] && echo "-f" || echo "")
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" aria2

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_aria2"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/aria2_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/aria2c "$OUT_DIR/libaria2c.so"
        write_meta "$OUT_DIR/libaria2c.so" "$ARIA2_VER"
        cd "$TERMUX_REPO"
    fi

    # 3. COMPILE TAR
    if [ -f "$OUT_DIR/libtar.so" ] && [ "$REBUILD_TAR" -eq 0 ]; then
        echo ">> libtar.so already exists. Skipping."
    else
        echo ">> Building GNU Tar..."
        FORCE_FLAG=$([ "$REBUILD_TAR" -eq 1 ] && echo "-f" || echo "")
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" tar

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_tar"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/tar_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/tar "$OUT_DIR/libtar.so"
        write_meta "$OUT_DIR/libtar.so" "$TAR_VER"
        cd "$TERMUX_REPO"
    fi

    # 4. COMPILE GZIP
    if [ -f "$OUT_DIR/libgzip.so" ] && [ "$REBUILD_GZIP" -eq 0 ]; then
        echo ">> libgzip.so already exists. Skipping."
    else
        echo ">> Building GNU Gzip..."
        FORCE_FLAG=$([ "$REBUILD_GZIP" -eq 1 ] && echo "-f" || echo "")
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" gzip

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_gzip"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/gzip_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/gzip "$OUT_DIR/libgzip.so"
        write_meta "$OUT_DIR/libgzip.so" "$GZIP_VER"
        cd "$TERMUX_REPO"
    fi

    # 5. COMPILE XZ UTILS
    if [ -f "$OUT_DIR/libxz.so" ] && [ "$REBUILD_XZ" -eq 0 ]; then
        echo ">> libxz.so already exists. Skipping."
    else
        echo ">> Building XZ Utils ($XZ_PKG_NAME)..."
        FORCE_FLAG=$([ "$REBUILD_XZ" -eq 1 ] && echo "-f" || echo "")
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" "$XZ_PKG_NAME"

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_xz"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/xz-utils_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/xz "$OUT_DIR/libxz.so"
        write_meta "$OUT_DIR/libxz.so" "$XZ_VER"
        cd "$TERMUX_REPO"
    fi

    # 6. COMPILE RSYNC
    if [ -f "$OUT_DIR/librsync.so" ] && [ "$REBUILD_RSYNC" -eq 0 ]; then
        echo ">> librsync.so already exists. Skipping."
    else
        echo ">> Healing sysroot and Building Rsync..."
        FORCE_FLAG=$([ "$REBUILD_RSYNC" -eq 1 ] && echo "-f" || echo "")
        # ADFA-5334: the TAR block deletes libiconv.so to force static tar; libiconv is then cached, so
        # this "healing" rebuild is skipped WITHOUT -f and libpopt fails to link -liconv. Force it so
        # libiconv.so is actually restored before libpopt/rsync link (completes the sysroot-healing intent).
        ./scripts/run-docker.sh ./build-package.sh -f -a "$TERMUX_ARCH" libiconv libpopt
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" rsync

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_rsync"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/rsync_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/rsync "$OUT_DIR/librsync.so"
        write_meta "$OUT_DIR/librsync.so" "$RSYNC_VER"
        cd "$TERMUX_REPO"
    fi

    # 7. COMPILE NANO
    if [ -f "$OUT_DIR/libnano.so" ] && [ "$REBUILD_NANO" -eq 0 ]; then
        echo ">> libnano.so already exists. Skipping. Use --rebuild-nano to force."
    else
        echo ">> Healing sysroot and Building Nano..."
        FORCE_FLAG=$([ "$REBUILD_NANO" -eq 1 ] && echo "-f" || echo "")
        # Ncurses must be explicitly built first so we get the .a files
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" ncurses
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" nano

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_nano"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/nano_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/nano "$OUT_DIR/libnano.so"
        write_meta "$OUT_DIR/libnano.so" "$NANO_VER"
        cd "$TERMUX_REPO"
    fi

    # 8. COMPILE LESS
    if [ -f "$OUT_DIR/libless.so" ] && [ "$REBUILD_LESS" -eq 0 ]; then
        echo ">> libless.so already exists. Skipping. Use --rebuild-less to force."
    else
        echo ">> Healing sysroot and Building Less..."
        FORCE_FLAG=$([ "$REBUILD_LESS" -eq 1 ] && echo "-f" || echo "")
        ./scripts/run-docker.sh ./build-package.sh $FORCE_FLAG -a "$TERMUX_ARCH" less

        EXTRACT_DIR="$BUILD_DIR/extract_${TERMUX_ARCH}_less"
        mkdir -p "$EXTRACT_DIR" && cd "$EXTRACT_DIR"
        DEB_DIR="$TERMUX_REPO/output"; if [ ! -d "$DEB_DIR" ]; then DEB_DIR="$TERMUX_REPO/debs"; fi

        rm -rf data control
        ar x "$DEB_DIR/less_"*"_$TERMUX_ARCH.deb" && tar xf data.tar.xz
        cp data/data/com.termux/files/usr/bin/less "$OUT_DIR/libless.so"
        write_meta "$OUT_DIR/libless.so" "$LESS_VER"
        cd "$TERMUX_REPO"
    fi

    echo ">> Done: $ANDROID_ARCH completed."
done

# ===================================================================
# SUPPLY CHAIN SECURITY & AUTOMATION (SBOM)
# ===================================================================
bash "$SCRIPT_DIR/make-manifest.sh" "$OUTPUT_DIR"

# ===================================================================
# 9. FIX WEB SERVER PERMISSIONS
# ===================================================================
echo ">> [IIAB] Fixing permissions for web server access..."
sudo chmod -R 755 "$OUTPUT_DIR"

echo ">> [IIAB] Assets prepared successfully!"
echo "==================================================================="
echo "STATIC BUILD SUCCESSFUL!"
echo "Your ninja binaries are ready at: $OUTPUT_DIR/jniLibs/"
echo "Your SBOM and Certs are ready at: $OUTPUT_DIR/"
echo "==================================================================="
