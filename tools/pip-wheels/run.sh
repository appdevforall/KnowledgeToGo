#!/bin/bash
# run.sh <set> <arm64|armv7l|armv8l>...: build the complete wheel store for one set, in Docker, and prove
# that a box installs the set from the store alone, with no compiler. Needs Docker with ARM emulation, or an ARM host.
# Result: out/wheels/*.whl (OUT changes the folder). PAGE is the published page: what it has is not built again.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash on Windows must not change the paths of the containers
here="$(cd "$(dirname "$0")" && { pwd -W 2>/dev/null || pwd; })"
OUT="${OUT:-$here/out}"
PAGE="${PAGE-https://k2go-download.appdevforall.org/pip/index.html}"
set_name="$1"; shift
[ -f "$here/sets/$set_name.txt" ] || { echo "no set: $set_name" >&2; exit 2; }
mkdir -p "$OUT/wheels" "$OUT/log"

in_docker() { # <platform> <image> <script> <args>...
  local platform="$1" image="$2"; shift 2
  docker run --rm --platform "$platform" -v "$here:/t:ro" -v "$OUT:/out" -e PAGE="$PAGE" "$image" bash "$@"
}

for system in "$@"; do
  case "$system" in
    arm64)         platform=linux/arm64 ;;
    armv7l|armv8l) platform=linux/arm/v7 ;;
    *) echo "unknown system: $system" >&2; exit 2 ;;
  esac
  echo "== $set_name, $system"
  if [ "$system" = armv7l ]; then
    # the slow Rust packages of this set, first
    while read -r package; do
      docker build -q --platform linux/amd64 -t k2go-pip-wheels:cross - < "$here/Dockerfile.cross"
      in_docker linux/amd64 k2go-pip-wheels:cross /t/build-cross.sh "$package" < /dev/null
    done < <(grep -v '^#' "$here/cross.txt" | tr -d '\r' | grep -xF -f "$here/sets/$set_name.txt" || true)
  fi
  if [ "$system" != armv8l ]; then
    docker build -q --platform "$platform" -t "k2go-pip-wheels:$system" - < "$here/Dockerfile"
    in_docker "$platform" "k2go-pip-wheels:$system" /t/build-set.sh "$set_name" "$system"
  fi
  in_docker "$platform" debian:trixie /t/test-set.sh "$set_name" "$system"
done
