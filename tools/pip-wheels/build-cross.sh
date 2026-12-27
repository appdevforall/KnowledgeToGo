#!/bin/bash
# build-cross.sh <package>: runs in the amd64 container (Dockerfile.cross). Makes the armv7l wheel of one Rust
# package, when PyPI, the published page and /out/wheels have none. build-set.sh then finds it in /out/wheels.
set -euo pipefail
package="$1"; log="/out/log/cross-$1.log"; t=armv7-unknown-linux-gnueabihf; cc=arm-linux-gnueabihf
if pip download -q --isolated --no-deps --only-binary :all: --python-version 3.13 --platform linux_armv7l --platform manylinux_2_31_armv7l \
  --platform manylinux2014_armv7l --find-links /out/wheels ${PAGE:+--find-links "$PAGE"} "$package" -d /tmp/have >/dev/null 2>&1; then
  echo "$package: a wheel is there ($(ls /tmp/have))"; exit 0
fi
export CC_armv7_unknown_linux_gnueabihf=$cc-gcc CXX_armv7_unknown_linux_gnueabihf=$cc-g++ AR_armv7_unknown_linux_gnueabihf=$cc-ar
export CARGO_TARGET_ARMV7_UNKNOWN_LINUX_GNUEABIHF_LINKER=$cc-gcc
start=$(date +%s); mkdir /tmp/src /tmp/new
if ! { pip download --isolated --no-deps --no-binary "$package" "$package" -d /tmp/src && tar -C /tmp/src -xzf /tmp/src/*.tar.gz \
  && cd /tmp/src/*/ && maturin build --release --target $t --compatibility linux -o /tmp/new; } > "$log" 2>&1; then
  grep -iE "^ *error" "$log" | head -20; echo "FAILED: $log"; exit 1
fi
echo "$package compiled on amd64, $(( $(date +%s) - start )) s"
OBJDUMP=$cc-objdump bash /t/scan-cp15.sh /tmp/new
cp /tmp/new/*.whl /out/wheels/
