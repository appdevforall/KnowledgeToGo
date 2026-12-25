#!/bin/sh
# Box fixup 04 (K2GO-692, ADR-K2GO-651): pip of this box also reads our page of wheels, so that a 32-bit phone
# does not compile them. A new box gets the same line from iiab-android (enable_custom_iiab_pip).
set -u

PAGE="https://k2go-download.appdevforall.org/pip/index.html"
CONF="${BOX_ROOT:-}/etc/pip.conf"

[ -f "$CONF" ] || { echo "NOT-APPLICABLE: no /etc/pip.conf"; exit 0; }
if grep -qxF "find-links=$PAGE" "$CONF"; then echo "APPLIED"; exit 0; fi
# pip stops with an error when a key is there two times
if grep -qE '^[[:space:]]*find-links' "$CONF"; then echo "NOT-APPLICABLE: the box has its own find-links"; exit 0; fi
grep -qxF "[global]" "$CONF" || { echo "NOT-APPLICABLE: no [global] part in /etc/pip.conf"; exit 0; }
if ! sed -i "s|^\[global\]\$|&\nfind-links=$PAGE|" "$CONF"; then echo "FAILED: cannot write /etc/pip.conf"; exit 1; fi
echo "CHANGED"
