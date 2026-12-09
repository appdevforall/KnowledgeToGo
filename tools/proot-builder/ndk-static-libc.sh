#!/bin/bash
# =============================================================================
# ndk-static-libc.sh: put the static-*.c replacements in the NDK libc.a.
# Author    : AppDevForAll
# Copyright : Copyright (c) 2026 AppDevForAll
#
# Runs in the termux builder container, from the termux-packages root, before
# the first build-package.sh (build_static.sh does it through run-docker.sh).
# Some NDK r30 libc.a members fail on old kernels (see each C file), so libc.a
# of both ARM ABIs must have our object in place of them (PATCHES below):
#   static-arc4random.c  arc4random aborts on Linux older than 4.14.
#   static-rename.c      rename uses renameat2 only: ENOSYS on Linux older
#                        than 3.15.
#
# The restricted AppArmor profile of run-docker.sh denies writes to
# /home/builder/lib (the NDK). So this script does not change the NDK:
#   build <dir>  writes each changed libc.a to <dir>, a folder below output/
#                (the profile allows writes there), and <dir>/install.list
#                with one "<file> <NDK libc.a>" line for each. The host copies
#                the files in with docker cp. A libc.a that already has all
#                our objects (the current build of each C file) gets no line.
#   check        stops with an error unless each NDK libc.a has the symbols
#                of each patch from our object only.
# Termux builds through a fuse-overlayfs view of this NDK folder, and it does
# not change libc.a, so the change shows in every static link. Dynamic
# binaries (aria2c) take the libc.so of the phone and do not use libc.a.
# =============================================================================
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
# <our C file, no .c>|<NDK members it replaces>|<symbols: one definition each, by our member>
PATCHES=(
    "static-arc4random|arc4random.o arc4random_uniform.o|arc4random arc4random_buf arc4random_uniform arc4random_mutex_lock arc4random_mutex_unlock"
    "static-rename|rename.o|rename renameat"
)
# The libc.a member of our object: <C file>-<first 12 hex digits of its SHA-256>.o. The builder
# container is used again from run to run and keeps the changed libc.a, so a changed C file must
# give a new member name: build then replaces the old member, and check fails until it does.
member_of() {
    echo "$1-$(sha256sum < "$HERE/$1.c" | cut -c1-12).o"
}
# NDK: termux properties.sh gives its path (it holds the NDK version of the pinned commit).
set +u
. ./scripts/properties.sh
set -u
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -x "$TC/bin/clang" ] || { echo "!! [IIAB] no NDK toolchain at $TC"; exit 1; }
echo ">> [IIAB] NDK: $(grep -m1 'Pkg.Revision' "$NDK/source.properties")"

# libc.a folder : clang target (API 24 = the minSdk; termux builds at the same level).
PAIRS=("aarch64-linux-android:aarch64-linux-android24" "arm-linux-androideabi:armv7a-linux-androideabi24")

# Exactly one definition of each symbol, and it is ours.
verify() {
    local a="$1" nm p member syms sym n all
    nm="$("$TC/bin/llvm-nm" -A "$a" 2>/dev/null || true)"
    for p in "${PATCHES[@]}"; do
        member="$(member_of "${p%%|*}")"; syms="${p##*|}"
        for sym in $syms; do
            n="$(grep -cE ":$member:.* T $sym\$" <<< "$nm" || true)"
            all="$(grep -cE " T $sym\$" <<< "$nm" || true)"
            [ "$n" = 1 ] && [ "$all" = 1 ] || { echo "!! [IIAB] $a: $sym defined $all time(s), $n by $member"; return 1; }
        done
    done
}

case "${1:-}" in
build)
    OUT="${2:?usage: $0 build <dir below output/>}"
    rm -rf "$OUT"
    mkdir -p "$OUT"
    : > "$OUT/install.list"
    for pair in "${PAIRS[@]}"; do
        abi="${pair%%:*}"
        lib="$TC/sysroot/usr/lib/$abi/libc.a"
        [ -f "$lib" ] || { echo "!! [IIAB] missing $lib"; exit 1; }
        # A variable, not a pipe: with pipefail, grep -q can stop llvm-ar with SIGPIPE.
        # docker cp writes in place: a stop during the copy leaves a broken libc.a in the container.
        members="$("$TC/bin/llvm-ar" t "$lib")" \
            || { echo "!! [IIAB] $lib is not a valid archive: remove the builder container and run again"; exit 1; }
        changed=0
        for p in "${PATCHES[@]}"; do
            src="${p%%|*}"; rest="${p#*|}"; old="${rest%%|*}"
            member="$(member_of "$src")"
            if grep -qx "$member" <<< "$members"; then
                echo ">> [IIAB] $lib already has $member"
                continue
            fi
            # An earlier build of our object (other hash, or no hash) is in place of the NDK members.
            prev="$(grep -xE "$src(-[0-9a-f]{12})?\.o" <<< "$members" || true)"
            if [ -n "$prev" ]; then
                echo ">> [IIAB] $lib: replace $(echo $prev), an old build of $src.c"
                old="$prev"
            else
                for o in $old; do
                    grep -qx "$o" <<< "$members" \
                        || { echo "!! [IIAB] $lib has no $o: the NDK changed, check this patch"; exit 1; }
                done
            fi
            mkdir -p "$OUT/$abi"
            [ "$changed" = 1 ] || cp "$lib" "$OUT/$abi/libc.a"
            changed=1
            "$TC/bin/clang" --target="${pair##*:}" -O2 -fPIC -Wall -Werror -c "$HERE/$src.c" -o "$OUT/$abi/$member"
            # shellcheck disable=SC2086 # one argument per member
            "$TC/bin/llvm-ar" d "$OUT/$abi/libc.a" $old
            "$TC/bin/llvm-ar" r "$OUT/$abi/libc.a" "$OUT/$abi/$member"
        done
        [ "$changed" = 1 ] || continue
        verify "$OUT/$abi/libc.a"
        echo "$abi/libc.a $lib" >> "$OUT/install.list"
        echo ">> [IIAB] $OUT/$abi/libc.a: ready for $lib"
    done
    ;;
check)
    for pair in "${PAIRS[@]}"; do
        lib="$TC/sysroot/usr/lib/${pair%%:*}/libc.a"
        verify "$lib"
        echo ">> [IIAB] $lib: each patch symbol from our object"
    done
    ;;
*)
    echo "usage: $0 build <dir below output/> | check" >&2
    exit 2
    ;;
esac
