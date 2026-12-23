#!/usr/bin/env bash
# Fill or refresh a local mirror of the K2Go rootfs tarballs from R2.
#
# Usage:
#   bash tools/rootfs-mirror/sync-rootfs-mirror.sh <mirror-root> [--verify] [--prune]
#   DRY_RUN=1 bash tools/rootfs-mirror/sync-rootfs-mirror.sh <mirror-root>   # plan only, no tarball download
#
# Guide: controller/docs/LOCAL_ROOTFS_MIRROR.md
#
# --verify  also check the SHA-256 of the files that are already there, and get a bad one again
# --prune   remove the old builds
#
# Environment (optional):
#   TIERS="basic standard full"            the tiers to copy
#   ABIS="arm64-v8a armeabi-v7a"           the ABIs to copy
#   CHANNELS="latest_"                     add "dev_latest_" for the K2GO-511 dev channel
#   PARALLEL=6                             files to download at the same time (1 = one by one)
#
# Result: <mirror-root>/rootfs/ holds byte-identical copies of the R2 files:
#   <channel><tier>_<abi>.meta4, <channel><tier>_<abi>.installed,
#   k2go_<build>_<tier>_<sha>_<abi>.tar.gz and its .minisig.
# Serve <mirror-root> on the LAN, then the base URL is http://<pc-ip>:<port>/rootfs
#
# Each tarball is checked against the size and SHA-256 of its meta4 before the pointer
# files move into place, so the mirror never points to a missing or bad tarball.
# A partial tarball (.part) resumes on the next run. Needs: bash, curl 7.66+, sha256sum.

set -euo pipefail

# The rootfs store: the same value as DownloadEndpoints.ROOTFS_STORE in the app.
R2="${R2:-https://pub-d64c885cef6c42db8c7925144d73d0ee.r2.dev}"
UA="K2Go"
ROOT="${1:?usage: $0 <mirror-root> [--verify] [--prune]}"
shift
PRUNE=0
VERIFY=0
for a in "$@"; do
  case "$a" in
    --prune)  PRUNE=1 ;;
    --verify) VERIFY=1 ;;
    *) echo "ERROR: unknown option: $a" >&2; exit 2 ;;
  esac
done
TIERS="${TIERS:-basic standard full}"
ABIS="${ABIS:-arm64-v8a armeabi-v7a}"
CHANNELS="${CHANNELS:-latest_}"
PARALLEL="${PARALLEL:-6}"

DIR="$ROOT/rootfs"
STAGE="$DIR/.staging"
mkdir -p "$DIR" "$STAGE"

get_small() { curl -fsS -A "$UA" --retry 3 --max-filesize 2097152 -o "$2" "$1"; }
field()     { grep -m1 -o "$1" "$2" | sed -n -E "1{$3;p}"; }
human()     { awk -v b="$1" 'BEGIN { printf "%.2f GB", b / 1e9 }'; }

# 1. Plan: get every pointer and signature into the staging folder, and check them.
declare -A NAME SIZE SHA
TOTAL=0
SEEN=" "
for ch in $CHANNELS; do
  for tier in $TIERS; do
    for abi in $ABIS; do
      p="${ch}${tier}_${abi}"
      get_small "$R2/$p.meta4" "$STAGE/$p.meta4"
      get_small "$R2/$p.installed" "$STAGE/$p.installed"
      n=$(field '<file name="[^"]*"' "$STAGE/$p.meta4" 's/.*name="([^"]*)"/\1/')
      s=$(field '<size>[0-9]*</size>' "$STAGE/$p.meta4" 's/<\/?size>//g')
      h=$(field '<hash type="sha-256">[0-9a-f]\{64\}</hash>' "$STAGE/$p.meta4" 's/.*>([0-9a-f]{64})<.*/\1/')
      case "$n" in
        k2go_[0-9][0-9][0-9][0-9].[0-9][0-9][0-9]_"$tier"_*_"$abi".tar.gz) ;;
        *) echo "ERROR: $p.meta4 names an unexpected file: '$n'" >&2; exit 1 ;;
      esac
      [ -n "$s" ] && [ -n "$h" ] || { echo "ERROR: $p.meta4 has no size or hash" >&2; exit 1; }
      NAME[$p]=$n; SIZE[$p]=$s; SHA[$p]=$h

      get_small "$R2/$n.minisig" "$STAGE/$n.minisig"
      tc=$(grep '^trusted comment: ' "$STAGE/$n.minisig" || true)
      case "$tc" in
        *"file=$n size=$s sha256=$h "*) ;;
        *) echo "ERROR: $n.minisig does not name this file, size and sha256" >&2; exit 1 ;;
      esac
      m=$(sha256sum "$STAGE/$p.meta4" | cut -d' ' -f1)
      case "$tc" in
        *"meta4=$m"*) ;;
        *) echo "WARN: the signed meta4= of $n is not the hash of $p.meta4: the phone check before download will refuse it" >&2 ;;
      esac

      have="(get)"
      [ -f "$DIR/$n" ] && [ "$(stat -c %s "$DIR/$n")" = "$s" ] && have="(present)"
      if [[ "$SEEN" != *" $n "* ]]; then
        SEEN="$SEEN$n "
        [ "$have" = "(get)" ] && TOTAL=$((TOTAL + s))
      fi
      printf '%-32s %-52s %10s %s\n' "$p" "$n" "$(human "$s")" "$have"
    done
  done
done
echo "To download: $(human "$TOTAL")"
df -h "$DIR" | tail -1 | awk '{ print "Free on the mirror disk: " $4 }'
if [ "${DRY_RUN:-0}" = "1" ]; then
  echo "DRY_RUN=1: stop before the tarball download."
  exit 0
fi

# 2. Tarballs: resume or get them in parallel, then check each size and SHA-256 against the meta4.
GET=()
TODO=()
SEEN=" "
for p in "${!NAME[@]}"; do
  n=${NAME[$p]}; s=${SIZE[$p]}
  [[ "$SEEN" == *" $n "* ]] && continue         # latest_ and dev_latest_ can name the same tarball
  SEEN="$SEEN$n "
  if [ -f "$DIR/$n" ] && [ "$(stat -c %s "$DIR/$n")" = "$s" ]; then
    [ "$VERIFY" = "1" ] || continue             # checked by the run that made it
    if [ "$(sha256sum "$DIR/$n" | cut -d' ' -f1)" = "${SHA[$p]}" ]; then
      echo "OK  $n sha-256 verified"
      continue
    fi
    echo "WARN: $n: wrong SHA-256, removed; getting it again" >&2
    rm -f "$DIR/$n"
  fi
  TODO+=("$p")
  if [ -f "$DIR/$n.part" ]; then
    have=$(stat -c %s "$DIR/$n.part")
    [ "$have" = "$s" ] && continue              # complete, only the check is missing
    [ "$have" -gt "$s" ] && rm -f "$DIR/$n.part"
  fi
  GET+=(-o "$DIR/$n.part" "$R2/$n")
done
if [ "${#GET[@]}" -gt 0 ]; then
  echo "== $((${#GET[@]} / 3)) files, up to $PARALLEL at a time"
  # HTTP/1.1: with HTTP/2, curl puts all the files on one connection, and the speed is that of one.
  # A failed file does not stop the others: the check below finds it.
  curl -f -A "$UA" --http1.1 --parallel --parallel-max "$PARALLEL" --retry 5 --retry-delay 10 \
    -C - "${GET[@]}" || echo "WARN: curl ended with error $?" >&2
fi
BAD=0
for p in "${TODO[@]}"; do
  n=${NAME[$p]}
  if [ "$(stat -c %s "$DIR/$n.part" 2>/dev/null || echo 0)" != "${SIZE[$p]}" ]; then
    echo "ERROR: $n: not complete; run again to resume" >&2
    BAD=1
  elif [ "$(sha256sum "$DIR/$n.part" | cut -d' ' -f1)" != "${SHA[$p]}" ]; then
    rm -f "$DIR/$n.part"
    echo "ERROR: $n: wrong SHA-256, partial file removed; run again" >&2
    BAD=1
  else
    mv "$DIR/$n.part" "$DIR/$n"
    echo "OK  $n sha-256 verified"
  fi
done
[ "$BAD" = "0" ] || exit 1

# 3. Signatures, then the pointers last: a pointer never names a missing tarball.
for p in "${!NAME[@]}"; do
  # latest_ and dev_latest_ can name the same tarball: move its signature one time.
  [ -f "$STAGE/${NAME[$p]}.minisig" ] && mv -f "$STAGE/${NAME[$p]}.minisig" "$DIR/"
done
for p in "${!NAME[@]}"; do
  mv -f "$STAGE/$p.installed" "$DIR/"
  mv -f "$STAGE/$p.meta4" "$DIR/"
done
rmdir "$STAGE" 2>/dev/null || true

# 4. Optional prune: remove tarballs and signatures that no pointer in the mirror names.
if [ "$PRUNE" = "1" ]; then
  keep=" "
  for f in "$DIR"/*.meta4; do
    keep="$keep$(field '<file name="[^"]*"' "$f" 's/.*name="([^"]*)"/\1/') "
  done
  for f in "$DIR"/k2go_*.tar.gz "$DIR"/k2go_*.tar.gz.minisig "$DIR"/k2go_*.tar.gz.part; do
    [ -e "$f" ] || continue
    b=$(basename "$f"); b=${b%.minisig}; b=${b%.part}
    if [[ "$keep" != *" $b "* ]]; then
      echo "prune $(basename "$f")"
      rm -f "$f"
    fi
  done
fi

echo "Mirror ready: $DIR"
echo "Serve it, for example:  cd \"$ROOT\" && rclone serve http . --addr :8000 --dir-cache-time 0s"
echo "Then on the phone, in the app terminal BEFORE 'iiab -l':"
echo "  echo http://<this-pc-ip>:8000/rootfs > ~/enable-local-rootfs"
