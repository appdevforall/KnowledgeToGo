#!/usr/bin/env bash
# =============================================================================
# source-versions.sh: the pinned and the newest source of each package (K2GO-622).
# Author: AppDevForAll
#
# Usage: source-versions.sh <dir>
# <dir> holds the source lists of one canary run (bins-build-test.yml), one folder per artifact:
# <dir>/pinned-termux-sources-<abi>/sources.tsv and <dir>/newest-termux-sources-<abi>/sources.tsv.
# Each line of a list: package, URL, SHA-256 (tab-separated). The source file name carries the
# version. Writes a Markdown table to stdout: the packages with a new source upstream first.
# A new SHA-256 with the same file name also counts (a GitHub archive or a re-release).
# Test: test-source-versions.sh.
# =============================================================================
set -euo pipefail
DIR="${1:?Usage: $0 <dir>}"

# Lines "<side>\t<package>\t<file>\t<sha>" for the lists of one side; nothing when it has no list.
side() {
    local f
    for f in "$DIR"/"$1"-termux-sources-*/sources.tsv; do
        [ -f "$f" ] || continue
        awk -F'\t' -v s="$1" '$2 ~ /^https?:\/\// {
            file = $2; sub(/[?#].*/, "", file); sub(/.*\//, "", file)
            print s "\t" $1 "\t" file "\t" $3 }' "$f"
    done
}

{ side pinned; side newest; } | sort -u | awk -F'\t' '
    { pkgs[$2] = 1; seen[$1] = 1
      if (index(" " files[$1, $2] " ", " " $3 " ") == 0) files[$1, $2] = files[$1, $2] (files[$1, $2] == "" ? "" : " ") $3
      shas[$1, $2] = shas[$1, $2] " " $4 }
    END {
        if (!seen["pinned"] || !seen["newest"]) {
            print "No pinned or no newest source list: no comparison."; exit 0 }
        n = 0; changed = 0; onlyp = 0; onlyn = 0
        for (p in pkgs) {
            a = files["pinned", p]; b = files["newest", p]
            if (a == "") state = "only newest"
            else if (b == "") state = "only pinned"
            else if (a != b) state = "new version"
            else if (shas["pinned", p] != shas["newest", p]) state = "same name, new SHA-256"
            else state = "same"
            if (state == "new version" || state == "same name, new SHA-256") changed++
            else if (state == "only pinned") onlyp++
            else if (state == "only newest") onlyn++
            row[++n] = (state == "same" ? "1" : "0") "\t" p "\t| " p " | " (a == "" ? "-" : a) " | " (b == "" ? "-" : b) " | " state " |"
        }
        print "### Pinned and newest sources"
        print changed " of " n " packages have a new source upstream (new version or new SHA-256)."
        print ""
        if (onlyp) { print onlyp " only in the pinned build: the newest build did not get to them, or upstream removed them."; print "" }
        if (onlyn) { print onlyn " only in the newest build: new in upstream."; print "" }
        print "| Package | Pinned | Newest | State |"
        print "|---|---|---|---|"
        fflush()
        cmd = "sort -t\"\t\" -k1,1 -k2,2 | cut -f3"
        for (i = 1; i <= n; i++) print row[i] | cmd
        close(cmd)
    }'
