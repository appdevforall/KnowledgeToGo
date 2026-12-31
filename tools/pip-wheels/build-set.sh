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
  # Replace any 32-bit wheel that carries the CP15 barrier (a prebuilt one from PyPI can) with one we
  # compile here. scan-cp15.sh skips 64-bit and pure wheels, so it is safe to run over the whole set.
  norm() { echo "$1" | tr '[:upper:]_' '[:lower:]-'; }
  bad="$(bash /t/scan-cp15.sh "$all" | sed -n 's/^HANGS  \([^ ][^ ]*\.whl\).*/\1/p' || true)"
  for whl in $bad; do
    pkg="${whl%%-*}"; rest="${whl#*-}"; ver="${rest%%-*}"
    # A Rust package is cross-built on amd64 (cross.txt); compiling it here under emulation takes
    # hours, so fail clearly instead and let the cross path own it.
    if grep -v '^#' /t/cross.txt | tr -d '\r' | while read -r c; do [ -n "$c" ] && echo "$(norm "$c")"; done \
       | grep -qxF "$(norm "$pkg")"; then
      echo "FAILED: $pkg has a CP15 barrier in its PyPI wheel but is a cross-built (Rust) package;"
      echo "        it must be cross-built on amd64 (cross.txt), not mirrored. $log"; exit 1
    fi
    echo "CP15 barrier in $whl -> recompile $pkg==$ver from source"
    rm -f "$all/$whl"
    pip3 wheel --isolated --no-cache-dir --no-binary "$pkg" --no-deps "$pkg==$ver" -w "$all" >> "$log" 2>&1 \
      || { echo "FAILED to recompile $pkg: $log"; exit 1; }
  done
  bash /t/scan-cp15.sh "$all" || { echo "FAILED: a CP15 barrier remains after recompile: $log"; exit 1; }
fi

shopt -s nullglob
whls=("$all"/*.whl)
[ "${#whls[@]}" -gt 0 ] && cp "${whls[@]}" /out/wheels/
echo "published ${#whls[@]} wheels for $name/$system"
