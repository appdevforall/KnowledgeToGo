#!/bin/sh
# Box fixup 01 (K2GO-651, ADR-K2GO-651): the Kolibri job checker polls job_storage.sqlite3 every
# 2 s, not every 0.2 s. Under PRoot the 0.2 s poll is the main idle CPU cost of Kolibri.
#
# Prints one result: APPLIED, CHANGED or NOT-APPLICABLE (with the reason). It checks before it
# changes, so a Kolibri where the patch does not fit stays as it is. Kolibri reads the file when
# it starts: the change has its effect at the next box start. BOX_ROOT (default /) is for tests.
set -u

ROOT="${BOX_ROOT:-/}"
PATCH="$(dirname "$0")/01-kolibri-job-poll.patch"
TARGET="${ROOT%/}/usr/lib/python3/dist-packages/kolibri/core/tasks/worker.py"
# By absolute path too: a deploy shell can have a reduced PATH.
PATCH_BIN="$(command -v patch 2>/dev/null || echo /usr/bin/patch)"
# -f: never ask a question (no terminal on the update path). -F0: the context must match exactly.
OPTS="-f -s -F0 -p1 --no-backup-if-mismatch"

[ -f "$PATCH" ] || { echo "FAILED: patch file not found: $PATCH"; exit 1; }
[ -f "$TARGET" ] || { echo "NOT-APPLICABLE: Kolibri is not installed"; exit 0; }
[ -x "$PATCH_BIN" ] || { echo "NOT-APPLICABLE: no patch command"; exit 0; }

# shellcheck disable=SC2086
if "$PATCH_BIN" $OPTS -R --dry-run -d "$ROOT" < "$PATCH" >/dev/null 2>&1; then
  echo "APPLIED"
  exit 0
fi
# shellcheck disable=SC2086
if ! "$PATCH_BIN" $OPTS --dry-run -d "$ROOT" < "$PATCH" >/dev/null 2>&1; then
  echo "NOT-APPLICABLE: the patch does not fit this Kolibri"
  exit 0
fi
# shellcheck disable=SC2086
"$PATCH_BIN" $OPTS -d "$ROOT" < "$PATCH" >/dev/null 2>&1 || { echo "FAILED: patch did not apply"; exit 1; }
echo "CHANGED"
