#!/usr/bin/env bash
# Self-test of source-copy.sh (K2GO-622): the copy URL of each source and the fallback order.
# No network: iiab_termux_download is a fake that fails for the hosts in $FAIL.
set -euo pipefail
cd "$(dirname "$0")"
. ./source-copy.sh

fails=0
check() {  # check <name> <expected> <actual>
    if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2', got '$3'"; fails=$((fails + 1)); fi
}

SHA=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
IIAB_COPY_BASE="https://copy.example"
C="https://copy.example/upstream/termux-src/$SHA"

# Each URL, from any host, gives the copy of its SHA-256 with the file name of the termux cache.
check "kerberos.org" "$C/krb5-1.22.2.tar.gz" "$(iiab_copy_url https://kerberos.org/dist/krb5/1.22/krb5-1.22.2.tar.gz "$SHA")"
check "GitHub archive" "$C/v2.6.tar.gz" "$(iiab_copy_url https://github.com/x/y/archive/refs/tags/v2.6.tar.gz "$SHA")"
check "samba.org" "$C/talloc-2.4.3.tar.gz" "$(iiab_copy_url https://www.samba.org/ftp/talloc/talloc-2.4.3.tar.gz "$SHA")"
check "query string" "$C/file.tar.gz" "$(iiab_copy_url "https://h.example/x/file.tar.gz?raw=true" "$SHA")"
check "key" "upstream/termux-src/$SHA/a.tar.xz" "$(iiab_copy_key https://h.example/p/a.tar.xz "$SHA")"
check "no SHA-256: no copy" "" "$(iiab_copy_url https://h.example/a.tar.gz "")"
check "not a SHA-256: no copy" "" "$(iiab_copy_url https://h.example/a.tar.gz SKIP_CHECKSUM)"
check "copy off: no copy" "" "$(IIAB_COPY_BASE="" iiab_copy_url https://h.example/a.tar.gz "$SHA")"

# The fallback order, with a fake download.
TERMUX_SCRIPTDIR="$(mktemp -d)"
trap 'rm -rf "$TERMUX_SCRIPTDIR"' EXIT
LOG="$TERMUX_SCRIPTDIR/output/iiab-sources"
TERMUX_PKG_NAME=krb5
FAIL=""
iiab_termux_download() { case "$1" in "$FAIL"*) return 1 ;; esac; echo "$1" > "$2"; }
URL=https://kerberos.org/dist/krb5/1.22/krb5-1.22.2.tar.gz
OUT="$TERMUX_SCRIPTDIR/out"

FAIL="https://kerberos.org/"
termux_download "$URL" "$OUT" "$SHA" >/dev/null && rc=0 || rc=$?
check "original fails: rc" 0 "$rc"
check "original fails: file from the copy" "$C/krb5-1.22.2.tar.gz" "$(cat "$OUT")"
check "original fails: copies.tsv" "krb5	$URL	$C/krb5-1.22.2.tar.gz" "$(cat "$LOG/copies.tsv")"

FAIL="https://nothing.example/"
termux_download "$URL" "$OUT" "$SHA" >/dev/null && rc=0 || rc=$?
check "original works: rc" 0 "$rc"
check "original works: file from the original" "$URL" "$(cat "$OUT")"
check "original works: copies.tsv unchanged" 1 "$(wc -l < "$LOG/copies.tsv")"

FAIL="https://"
termux_download "$URL" "$OUT" "$SHA" >/dev/null && rc=0 || rc=$?
check "original and copy fail: rc" 1 "$rc"
termux_download "$URL" "$OUT" >/dev/null && rc=0 || rc=$?
check "no SHA-256 and original fails: rc" 1 "$rc"

check "sources.tsv lists each call" 4 "$(wc -l < "$LOG/sources.tsv")"
check "sources.tsv line" "krb5	$URL	$SHA" "$(head -n 1 "$LOG/sources.tsv")"

[ "$fails" = 0 ] && echo "PASS" || { echo "$fails check(s) failed"; exit 1; }
