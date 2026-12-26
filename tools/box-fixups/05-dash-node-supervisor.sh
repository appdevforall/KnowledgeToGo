#!/bin/sh
# Box fixup 05 (K2GO-692, ADR-K2GO-651): end a dash-node supervisor that ignores TERM, because `pdsm stop` cannot
# end it. An update script older than dash-node 1.7.1 makes one, and that script still runs for the first update.
#
# No restart: the server process continues, and the next box start makes a supervisor that can be stopped.
set -u

PIDFILE="${BOX_ROOT:-}/var/run/dash-node.sup.pid"

result="NOT-APPLICABLE: no dash-node supervisor runs"
for pid in $(pgrep -f '^sh -c while :; do node "\$ENTRY"'); do
  # SigIgn is a hex mask: TERM (15) is the bit 0x4000.
  case "$(sed -n 's/^SigIgn:[[:space:]]*//p' "/proc/$pid/status" 2>/dev/null)" in
    *[4-7c-f]???)
      kill -9 "$pid" || { echo "FAILED: cannot end the supervisor $pid"; exit 1; }
      [ "$(cat "$PIDFILE" 2>/dev/null)" != "$pid" ] || rm -f "$PIDFILE"
      result="CHANGED" ;;
    ?*) [ "$result" = "CHANGED" ] || result="APPLIED" ;;
  esac
done
echo "$result"
