#!/bin/sh
# Box fixup 04 (K2GO-692 follow-up, ADR-K2GO-651): pip of this box reads our R2 page of wheels so a
# phone never compiles them on-device. PyPI stays the default index; our page is a find-links
# complement/fallback that REPLACES the old iiab.switnet.org index (removed here when present), so if
# PyPI ever drops an ARM wheel our page still has it. prefer-binary: when PyPI has no binary (or a
# newer version with none), pip takes ours. A new box gets the same lines from iiab-android
# (enable_custom_iiab_pip).
set -u

PAGE="https://k2go-download.appdevforall.org/pip/index.html"
CONF="${BOX_ROOT:-}/etc/pip.conf"
OLD_INDEX="iiab.switnet.org"

[ -f "$CONF" ] || { echo "NOT-APPLICABLE: no /etc/pip.conf"; exit 0; }
grep -qxF "[global]" "$CONF" || { echo "NOT-APPLICABLE: no [global] part in /etc/pip.conf"; exit 0; }

changed=0

# 1) Retire the old switnet index line, if present (our page replaces it).
if grep -qE "^[[:space:]]*extra-index-url[[:space:]]*=.*$OLD_INDEX" "$CONF"; then
  if ! sed -i "\|^[[:space:]]*extra-index-url[[:space:]]*=.*$OLD_INDEX|d" "$CONF"; then
    echo "FAILED: cannot write /etc/pip.conf"; exit 1
  fi
  changed=1
fi

# 2) Ensure our page is a find-links.
if grep -qxF "find-links=$PAGE" "$CONF"; then
  :                                   # already ours
elif grep -qE '^[[:space:]]*find-links' "$CONF"; then
  # the box has a different find-links; do not add a second (pip errors on a duplicate key)
  if [ "$changed" = 1 ]; then
    echo "CHANGED: switnet removed; kept the box's own find-links"
  else
    echo "NOT-APPLICABLE: the box has its own find-links"
  fi
  exit 0
else
  ADD="find-links=$PAGE"
  grep -qE '^[[:space:]]*prefer[-_]binary' "$CONF" || ADD="prefer-binary=true\n$ADD"
  if ! sed -i "s|^\[global\]\$|&\n$ADD|" "$CONF"; then
    echo "FAILED: cannot write /etc/pip.conf"; exit 1
  fi
  changed=1
fi

[ "$changed" = 1 ] && echo "CHANGED" || echo "APPLIED"
