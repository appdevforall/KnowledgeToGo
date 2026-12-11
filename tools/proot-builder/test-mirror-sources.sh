#!/usr/bin/env bash
# =============================================================================
# test-mirror-sources.sh: self-test for mirror-sources.sh (K2GO-622).
# Author: AppDevForAll
#
# Runs the script against fake curl and aws commands. No network, no secrets.
# The mirror job runs it before it touches R2.
# =============================================================================
set -uo pipefail
SCRIPT="$(realpath "$(dirname "$0")/mirror-sources.sh")"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT
STUB="$ROOT/stub"; STATE="$ROOT/state"
mkdir -p "$STUB" "$STATE/web"
fails=0
check() {
    if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected [$2], got [$3]"; fails=$((fails + 1)); fi
}

# Fake curl: the file of a URL is $STATE/web/<file name>; no file = the host does not answer.
cat > "$STUB/curl" <<'EOF'
#!/usr/bin/env bash
while [ $# -gt 1 ]; do case "$1" in -o) out="$2"; shift 2 ;; *) shift ;; esac; done
[ -f "$STATE/web/$(basename "$1")" ] && cp "$STATE/web/$(basename "$1")" "$out"
EOF
# Fake aws: head-object succeeds when the key is in $STATE/r2; s3 cp adds the key.
cat > "$STUB/aws" <<'EOF'
#!/usr/bin/env bash
[ "$1" = "--endpoint-url" ] && shift 2
case "$1 $2" in
    "s3api head-object")
        while [ $# -gt 0 ]; do case "$1" in --key) key="$2"; shift 2 ;; *) shift ;; esac; done
        grep -qxF "$key" "$STATE/r2" 2>/dev/null ;;
    "s3 cp") key="${4#s3://*/}"
        grep -qxF "$key" "$STATE/fail-upload" 2>/dev/null && exit 1
        echo "$key" >> "$STATE/r2"; echo "$key" >> "$STATE/uploaded" ;;
    *) echo "fake aws: unexpected $*" >&2; exit 9 ;;
esac
EOF
chmod +x "$STUB/curl" "$STUB/aws"
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN
export PATH="$STUB:$PATH" STATE BUCKET_NAME=bucket R2_ACCOUNT_ID=account

sha() { printf '%s' "$1" | sha256sum | cut -d' ' -f1; }
printf 'a' > "$STATE/web/a.tar.gz"; A="$(sha a)"
printf 'b' > "$STATE/web/b.tar.xz"; B="$(sha b)"
echo "sources/termux-src/$A/a.tar.gz" > "$STATE/r2"
LIST="$ROOT/sources.tsv"
{
    printf 'pa\thttps://h1.example/a.tar.gz\t%s\n' "$A"
    printf 'pb\thttps://h2.example/b.tar.xz\t%s\n' "$B"
    printf 'pb\thttps://h2.example/b.tar.xz\t%s\n' "$B"
    printf 'pc\thttps://h3.example/c.tar.gz\t\n'
    printf 'pd\tfile:///home/builder/d\t%s\n' "$A"
} > "$LIST"

out="$(bash "$SCRIPT" "$LIST" 2>&1)"; rc=$?
check "all sources on R2: rc" 0 "$rc"
check "only the missing source is uploaded, one time" "sources/termux-src/$B/b.tar.xz" "$(cat "$STATE/uploaded")"
check "summary" "Sources on R2: 1 were there, 1 added, 0 missing." "$(echo "$out" | tail -n 1)"

: > "$STATE/uploaded"
printf 'pe\thttps://h4.example/e.tar.gz\t%s\n' "$(sha e)" >> "$LIST"
out="$(bash "$SCRIPT" "$LIST" 2>&1)"; rc=$?
check "a source the host does not give: rc" 1 "$rc"
check "a source the host does not give: error" 1 "$(echo "$out" | grep -c '^::error::not on R2: sources/termux-src/.*/e.tar.gz')"

printf 'other' > "$STATE/web/e.tar.gz"
out="$(bash "$SCRIPT" "$LIST" 2>&1)"; rc=$?
check "a wrong SHA-256: rc" 1 "$rc"
check "a wrong SHA-256: nothing uploaded" "" "$(cat "$STATE/uploaded")"

# An upload that fails: the next sources still go up, the summary is written, rc 1.
: > "$STATE/uploaded"
printf 'f' > "$STATE/web/f.tar.gz"; printf 'g' > "$STATE/web/g.tar.gz"
printf 'pf\thttps://h5.example/f.tar.gz\t%s\npg\thttps://h6.example/g.tar.gz\t%s\n' "$(sha f)" "$(sha g)" > "$LIST"
echo "sources/termux-src/$(sha f)/f.tar.gz" > "$STATE/fail-upload"
out="$(bash "$SCRIPT" "$LIST" 2>&1)"; rc=$?
check "a failed upload: rc" 1 "$rc"
check "a failed upload: the next source goes up" "sources/termux-src/$(sha g)/g.tar.gz" "$(cat "$STATE/uploaded")"
check "a failed upload: summary" "Sources on R2: 0 were there, 1 added, 1 missing." "$(echo "$out" | tail -n 1)"

[ "$fails" = 0 ] && echo "PASS" || { echo "$fails check(s) failed"; exit 1; }
