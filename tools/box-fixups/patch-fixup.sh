# tools/box-fixups/patch-fixup.sh : K2GO-685 / ADR-K2GO-651
#
# The common part of the box fixups that apply one patch file to one file of the box. A fixup sets
# PATCH, TARGET (path with no first slash) and MISSING (the reason when TARGET is not there), then
# sources this file. It is not a fixup: its name has no number, so run-box-fixups.sh skips it.
#
# Prints one result: APPLIED, CHANGED or NOT-APPLICABLE (with the reason). It checks before it
# changes, so a file where the patch does not fit stays as it is. BOX_ROOT (default /) is for tests.
ROOT="${BOX_ROOT:-/}"
# By absolute path too: a deploy shell can have a reduced PATH.
PATCH_BIN="$(command -v patch 2>/dev/null || echo /usr/bin/patch)"
# -f: never ask a question (no terminal on the update path). -F0: the context must match exactly.
OPTS="-f -s -F0 -p1 --no-backup-if-mismatch"

[ -f "$PATCH" ] || { echo "FAILED: patch file not found: $PATCH"; exit 1; }
[ -f "${ROOT%/}/$TARGET" ] || { echo "NOT-APPLICABLE: $MISSING"; exit 0; }
[ -x "$PATCH_BIN" ] || { echo "NOT-APPLICABLE: no patch command"; exit 0; }

# shellcheck disable=SC2086
if "$PATCH_BIN" $OPTS -R --dry-run -d "$ROOT" < "$PATCH" >/dev/null 2>&1; then
  echo "APPLIED"
  exit 0
fi
# shellcheck disable=SC2086
if ! "$PATCH_BIN" $OPTS --dry-run -d "$ROOT" < "$PATCH" >/dev/null 2>&1; then
  echo "NOT-APPLICABLE: the patch does not fit the file of this box"
  exit 0
fi
# shellcheck disable=SC2086
"$PATCH_BIN" $OPTS -d "$ROOT" < "$PATCH" >/dev/null 2>&1 || { echo "FAILED: patch did not apply"; exit 1; }
echo "CHANGED"
