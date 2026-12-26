#!/bin/sh
# Box fixup 05 (K2GO-692, ADR-K2GO-651): replace a dash-node supervisor that ignores TERM, because `pdsm stop`
# cannot end it. An update script older than dash-node 1.7.1 makes one, and that script still runs for the first
# update. It restarts dash-node: with no supervisor, a crash of the server would restart the whole box.
set -u

PDSM="${PDSM:-/usr/local/bin/pdsm}"

result="NOT-APPLICABLE: no dash-node supervisor runs"
for pid in $(pgrep -f '^sh -c while :; do node "\$ENTRY"'); do
  # SigIgn is a hex mask: TERM (15) is the bit 0x4000.
  case "$(sed -n 's/^SigIgn:[[:space:]]*//p' "/proc/$pid/status" 2>/dev/null)" in
    *[4-7c-f]???)
      kill -9 "$pid" || { echo "FAILED: cannot end the supervisor $pid"; exit 1; }
      result="CHANGED" ;;
    ?*) [ "$result" = "CHANGED" ] || result="APPLIED" ;;
  esac
done
# The update script ignores TERM, and a shell cannot undo what it got at its start: env does it.
if [ "$result" = "CHANGED" ] && ! env --default-signal=INT,TERM "$PDSM" restart dash-node >/dev/null 2>&1; then
  echo "FAILED: dash-node did not restart"; exit 1
fi
echo "$result"
