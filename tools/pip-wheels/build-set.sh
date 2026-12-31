#!/bin/bash
# build-set.sh <set> <system>: runs in the build container (run.sh). pip resolves the whole set; we
# publish EVERY resolved wheel (the prebuilt ones from PyPI mirrored, plus the ones we compile), so
# our page is a complete, standalone store per arch: a phone installs the set from our page alone,
# never compiling on-device, even if PyPI later drops a wheel.
# On armv7l (the 32-bit wheel, which also serves a 32-bit userland on a 64-bit kernel) every wheel we
# publish must be free of the CP15 barrier that hangs on a 64-bit kernel. A prebuilt wheel that
# carries it is recompiled from source (our toolchain does not emit the barrier) and rescanned.
set -euo pipefail
name="$1"; system="$2"; log="/out/log/build-$1-$2.log"; all="$(mktemp -d)"
echo "$(uname -m), $(dpkg --print-architecture), $(python3 --version), $(rustc --version | cut -d' ' -f1,2)"
start=$(date +%s); rc=0
pip3 wheel --isolated --no-cache-dir --prefer-binary --find-links /out/wheels ${PAGE:+--find-links "$PAGE"} \
  -r "/t/sets/$name.txt" -w "$all" > "$log" 2>&1 || rc=$?
if [ "$rc" != 0 ]; then grep -E "^ *(error|ERROR)" "$log" | head -20; echo "FAILED: $log"; exit "$rc"; fi
compiled="$(grep -c "Created wheel for" "$log" || true)"
echo "$(find "$all" -name '*.whl' | wc -l) wheels resolved ($compiled compiled), $(( $(date +%s) - start )) s"

if [ "$system" = armv7l ]; then
  # Every 32-bit wheel we publish must be free of the ARMv6 CP15 barrier that hangs when a 64-bit
  # kernel emulates it. scan-cp15.sh skips 64-bit and pure wheels, so it is safe over the whole set.
  # A package in cp15-exceptions.txt carries that barrier in a prebuilt bundled binary we cannot
  # rebuild; PyPI serves it (it is not a gap), so we do not publish it and do not fail. Any OTHER
  # 32-bit wheel with the barrier fails the build on purpose: we do not ship a wheel that hangs.
  norm() { echo "$1" | tr 'A-Z_' 'a-z-'; }
  exc="$(grep -v '^#' /t/cp15-exceptions.txt | tr -d '\r' | while read -r p; do [ -n "$p" ] && norm "$p"; done || true)"
  bad="$(bash /t/scan-cp15.sh "$all" | sed -n 's/^HANGS  \([^ ][^ ]*\.whl\).*/\1/p' || true)"
  fail=0
  for whl in $bad; do
    pkg="$(norm "${whl%%-*}")"
    if echo "$exc" | grep -qxF "$pkg"; then
      echo "CP15 barrier in $whl -> not published; PyPI serves $pkg (cp15-exceptions.txt)"
      rm -f "$all/$whl"
    else
      echo "CP15 barrier in $whl ($pkg) is not in cp15-exceptions.txt: a wheel that hangs must not ship"
      fail=1
    fi
  done
  [ "$fail" = 0 ] || { echo "FAILED: unexpected CP15 barrier, see $log"; exit 1; }
fi

shopt -s nullglob
whls=("$all"/*.whl)
[ "${#whls[@]}" -gt 0 ] && cp "${whls[@]}" /out/wheels/
echo "published ${#whls[@]} wheels for $name/$system"
