#!/usr/bin/env bash
# =============================================================================
# test-source-versions.sh: self-test for source-versions.sh (K2GO-622).
# Author: AppDevForAll
#
# Runs the script on small source lists. No network. The canary job runs it before the table.
# =============================================================================
set -uo pipefail
SCRIPT="$(realpath "$(dirname "$0")/source-versions.sh")"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT
fails=0
check() {
    if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected [$2], got [$3]"; fails=$((fails + 1)); fi
}
A=$(printf 'a%.0s' {1..64}); B=$(printf 'b%.0s' {1..64}); C=$(printf 'c%.0s' {1..64})
list() { mkdir -p "$ROOT/$1"; printf '%b' "$2" > "$ROOT/$1/sources.tsv"; }

list pinned-termux-sources-arm64-v8a "krb5\thttps://kerberos.org/dist/krb5-1.22.2.tar.gz\t$A\nless\thttps://h.example/less-685.tar.gz\t$B\nzlib\thttps://h.example/zlib-1.3.tar.xz\t$C\nproot\thttps://github.com/termux/proot/archive/v5.zip?x=1\t$A\n"
list pinned-termux-sources-armeabi-v7a "krb5\thttps://kerberos.org/dist/krb5-1.22.2.tar.gz\t$A\nold\thttps://h.example/old-1.tar.gz\t$B\n"
list newest-termux-sources-arm64-v8a "krb5\thttps://kerberos.org/dist/krb5-1.22.3.tar.gz\t$B\nless\thttps://h.example/less-685.tar.gz\t$B\nzlib\thttps://h.example/zlib-1.3.tar.xz\t$A\nproot\thttps://github.com/termux/proot/archive/v5.zip\t$A\nnew\thttps://h.example/new-2.tar.gz\t$C\n"

out="$(bash "$SCRIPT" "$ROOT")"
check "new version" "| krb5 | krb5-1.22.2.tar.gz | krb5-1.22.3.tar.gz | new version |" "$(echo "$out" | grep '^| krb5 ')"
check "same" "| less | less-685.tar.gz | less-685.tar.gz | same |" "$(echo "$out" | grep '^| less ')"
check "same name, new SHA-256" "| zlib | zlib-1.3.tar.xz | zlib-1.3.tar.xz | same name, new SHA-256 |" "$(echo "$out" | grep '^| zlib ')"
check "query string ignored" "| proot | v5.zip | v5.zip | same |" "$(echo "$out" | grep '^| proot ')"
check "only pinned" "| old | old-1.tar.gz | - | only pinned |" "$(echo "$out" | grep '^| old ')"
check "only newest" "| new | - | new-2.tar.gz | only newest |" "$(echo "$out" | grep '^| new ')"
check "count of new sources" "2 of 6 packages" "$(echo "$out" | grep -o '^[0-9]* of [0-9]* packages')"
check "count of only pinned" "1 only in the pinned build" "$(echo "$out" | grep -o '^[0-9]* only in the pinned build')"
check "count of only newest" "1 only in the newest build" "$(echo "$out" | grep -o '^[0-9]* only in the newest build')"
check "changed rows first" "| krb5 |,| less |" "$(echo "$out" | grep -n '^| \(krb5\|less\) ' | sort -n | cut -d: -f2 | cut -c1-8 | paste -sd, | sed 's/ *,/,/; s/ *$//')"

rm -rf "$ROOT"/newest-*
check "no newest list: no table" "No pinned or no newest source list: no comparison." "$(bash "$SCRIPT" "$ROOT")"
check "no list at all: rc 0" 0 "$(bash "$SCRIPT" "$ROOT/none" >/dev/null 2>&1; echo $?)"

[ "$fails" = 0 ] && echo PASS || { echo "FAILED: $fails"; exit 1; }
