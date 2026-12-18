#!/bin/sh
# tools/run-box-fixups.sh : K2GO-651 / ADR-K2GO-651
#
# Run each box fixup (tools/box-fixups/NN-*.sh) in number order, inside the box. One log line per
# fixup: its result (APPLIED, CHANGED, NOT-APPLICABLE or FAILED) and its time in seconds. A fixup
# that fails or does not apply does not stop the next one, and this script always exits 0: the
# caller (a deploy or a dash-node update) must not fail because of a fixup.
#
# Started by tools/setup-proot-logging.sh, which every deploy path runs from the fetched clone,
# also the rebuild script of an old box.
set -u

DIR="$(cd "$(dirname "$0")" && pwd)/box-fixups"
for f in "$DIR"/[0-9][0-9]-*.sh; do
  [ -f "$f" ] || continue
  name="$(basename "$f" .sh)"
  t0="$(date +%s)"
  out="$(sh "$f" 2>&1)"
  rc=$?
  t1="$(date +%s)"
  [ -n "$out" ] || out="FAILED: no result"
  [ "$rc" -eq 0 ] || out="$out (exit $rc)"
  echo "[k2go-fixup] $name: $(printf '%s' "$out" | tail -n 1) ($((t1 - t0)) s)"
done
exit 0
