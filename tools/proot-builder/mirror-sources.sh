#!/usr/bin/env bash
# =============================================================================
# mirror-sources.sh: put each termux source of a list on R2, found by its SHA-256 (K2GO-622).
# Author: AppDevForAll
#
# Usage: mirror-sources.sh <sources.tsv>...
#   A line is: package <TAB> URL <TAB> SHA-256 (the sources.tsv that the build writes).
#   A line with no SHA-256 or with a URL that is not HTTP(S) is skipped: the fallback needs the
#   SHA-256 to check the copy. A source that is on R2 is skipped. A new source is downloaded
#   from its original URL, checked against its SHA-256 and uploaded. Nothing is deleted or
#   overwritten. At the end each source of the list must be on R2, else the script fails.
# Env: BUCKET_NAME, R2_ACCOUNT_ID, AWS_* credentials. Needs curl, sha256sum and aws.
# Self-test: test-mirror-sources.sh.
# =============================================================================
set -euo pipefail
: "${BUCKET_NAME:?}" "${R2_ACCOUNT_ID:?}"
. "$(dirname "$0")/source-copy.sh"

s3() { aws --endpoint-url "https://${R2_ACCOUNT_ID}.r2.cloudflarestorage.com" "$@"; }
on_r2() { s3 s3api head-object --bucket "$BUCKET_NAME" --key "$1" >/dev/null 2>&1; }

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
present=0; added=0; missing=0
while IFS=$'\t' read -r url sha; do
    key="$(iiab_copy_key "$url" "$sha")"
    if on_r2 "$key"; then present=$((present + 1)); continue; fi
    f="$work/$(basename "$url")"
    if curl -fsSL --retry 5 --retry-all-errors --connect-timeout 30 --speed-limit 1000 --speed-time 60 \
            -o "$f" "$url" && [ "$(sha256sum "$f" | cut -d' ' -f1)" = "$sha" ]; then
        # A failed upload does not stop the loop: the check below counts the source as missing.
        if s3 s3 cp "$f" "s3://$BUCKET_NAME/$key" --no-progress; then added=$((added + 1))
        else echo "::error::the upload of $key failed"; fi
    else
        echo "::error::$url: the download failed, or its SHA-256 is not $sha"
    fi
    rm -f "$f"
    on_r2 "$key" || { echo "::error::not on R2: $key ($url)"; missing=$((missing + 1)); }
done < <(cat "$@" | awk -F'\t' '$2 ~ /^https?:\/\// && $3 ~ /^[0-9a-f]{64}$/ { print $2 "\t" $3 }' | sort -u)

echo "Sources on R2: $present were there, $added added, $missing missing."
[ "$missing" = 0 ]
