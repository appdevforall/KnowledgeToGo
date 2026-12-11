#!/usr/bin/env bash
# =============================================================================
# wait-run-artifact.sh: wait until one of the named artifacts exists in this
# workflow run. Jobs of one run use small artifacts as signals (K2GO-635).
#
# Usage: wait-run-artifact.sh --timeout-min N [--after TIME] NAME [NAME...]
#   --after TIME  count only an artifact made at or after TIME (ISO 8601, UTC,
#                 as the GitHub API gives it), for example the start of this
#                 run attempt.
# Output: the name of the first artifact found, on stdout.
# Exit: 0 = found. 1 = timeout. 2 = usage error, or the API failed 10 times
#       in sequence.
# Needs: gh, GH_TOKEN (actions: read), GITHUB_REPOSITORY, GITHUB_RUN_ID.
# WAIT_INTERVAL_S sets the time between two checks (default 20).
# Copyright (c) 2026 AppDevForAll.
# =============================================================================
set -u

TIMEOUT_MIN=""; AFTER=""
while [ $# -gt 0 ]; do
  case "$1" in
    --timeout-min) TIMEOUT_MIN="${2:-}"; shift 2 || exit 2 ;;
    --after) AFTER="${2:-}"; shift 2 || exit 2 ;;
    -h|--help) grep '^#' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    --) shift; break ;;
    -*) echo "Unknown arg: $1" >&2; exit 2 ;;
    *) break ;;
  esac
done
case "$TIMEOUT_MIN" in ''|*[!0-9]*) echo "--timeout-min must be a number of minutes" >&2; exit 2 ;; esac
[ $# -ge 1 ] || { echo "Give one or more artifact names" >&2; exit 2; }
case "$AFTER" in ''|[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]T*Z) ;; *) echo "--after must be an ISO 8601 UTC time" >&2; exit 2 ;; esac
: "${GITHUB_REPOSITORY:?}" "${GITHUB_RUN_ID:?}"

INTERVAL="${WAIT_INTERVAL_S:-20}"
deadline=$(( $(date +%s) + TIMEOUT_MIN * 60 ))
errors=0
echo "Waiting up to $TIMEOUT_MIN min for: $*${AFTER:+ (made at or after $AFTER)}" >&2
while :; do
  for name in "$@"; do
    if count="$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/artifacts?name=$name" --jq "[.artifacts[] | select(.created_at >= \"$AFTER\")] | length")"; then
      errors=0
      if [ "${count:-0}" -gt 0 ] 2>/dev/null; then
        echo "Found: $name" >&2
        echo "$name"
        exit 0
      fi
    else
      errors=$((errors + 1))
      if [ "$errors" -ge 10 ]; then
        echo "The artifacts API failed 10 times in sequence" >&2
        exit 2
      fi
    fi
  done
  if [ "$(date +%s)" -ge "$deadline" ]; then
    echo "Timeout after $TIMEOUT_MIN min: none of these artifacts exists: $*" >&2
    exit 1
  fi
  sleep "$INTERVAL"
done
