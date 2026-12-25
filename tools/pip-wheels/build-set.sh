#!/bin/bash
# build-set.sh <set> <system>: runs in the build container (run.sh). pip gets each package of the set.
# The packages that pip must compile are the gaps of PyPI: only their wheels go to /out/wheels.
set -euo pipefail
name="$1"; log="/out/log/build-$1-$2.log"; all="$(mktemp -d)"
echo "$(uname -m), $(dpkg --print-architecture), $(python3 --version), $(rustc --version | cut -d' ' -f1,2)"
start=$(date +%s); rc=0
pip3 wheel --isolated --no-cache-dir --prefer-binary --find-links /out/wheels ${PAGE:+--find-links "$PAGE"} \
  -r "/t/sets/$name.txt" -w "$all" > "$log" 2>&1 || rc=$?
if [ "$rc" != 0 ]; then grep -E "^ *(error|ERROR)" "$log" | head -20; echo "FAILED: $log"; exit "$rc"; fi
mapfile -t built < <(sed -n 's/.*Created wheel for .*filename=\([^ ]*\).*/\1/p' "$log" | sort -u)
echo "$(find "$all" -name '*.whl' | wc -l) packages, ${#built[@]} compiled, $(( $(date +%s) - start )) s"
[ "${#built[@]}" -gt 0 ] || exit 0
new="$(mktemp -d)"
for wheel in "${built[@]}"; do cp "$all/$wheel" "$new/"; done
bash /t/scan-cp15.sh "$new"
cp "$new"/*.whl /out/wheels/
