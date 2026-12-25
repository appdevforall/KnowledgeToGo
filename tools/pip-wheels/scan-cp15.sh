#!/bin/bash
# scan-cp15.sh <folder>: fail when a 32-bit wheel has a CP15 barrier between ldrex and strex. On a
# 64-bit kernel, which emulates that barrier, such a loop never ends (K2GO-692, curl_cffi).
set -euo pipefail
OBJDUMP="${OBJDUMP:-objdump}"; command -v "$OBJDUMP" >/dev/null || { echo "no $OBJDUMP: cannot scan"; exit 2; }
bad=0
for wheel in "$1"/*.whl; do
  dir="$(mktemp -d)"; python3 -m zipfile -e "$wheel" "$dir"; hits=0
  while IFS= read -r -d '' file; do
    case "$("$OBJDUMP" -f "$file" 2>/dev/null || true)" in *elf32-littlearm*) ;; *) continue ;; esac
    n="$("$OBJDUMP" -d --no-show-raw-insn "$file" | awk '
      /\tldrex/ { at = NR; barrier = 0 }
      /mcr\t15, 0, [a-z0-9]+, cr7, cr10, \{5\}/ { if (at && NR - at < 14) barrier = 1 }
      /\tstrex/ { if (barrier && NR - at < 16) n++; barrier = 0 }
      END { print n + 0 }')"
    hits=$((hits + n))
  done < <(find "$dir" -type f -print0)
  rm -rf "$dir"
  if [ "$hits" = 0 ]; then echo "ok     $(basename "$wheel")"; else echo "HANGS  $(basename "$wheel") ($hits loops)"; bad=1; fi
done
exit "$bad"
