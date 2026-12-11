#!/bin/bash
# Download resilience for termux-packages: patch scripts/build/termux_download.sh of a checkout.
# Usage: patch-termux-download.sh <termux_download.sh> on|off
#   on  = the original host (with known mirrors), then the K2Go copy on R2 (K2GO-622).
#   off = the original hosts only (the canary of the newest upstream).
# build_static.sh runs it on each build. bins-build-test.yml runs it for the R2 fallback test.
set -e
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
TDL="$1"
case "$2" in
    on)  COPY_BASE="https://pub-d64c885cef6c42db8c7925144d73d0ee.r2.dev" ;;  # bucket k2go-rootfs
    off) COPY_BASE="" ;;
    *)   echo "Usage: $0 <termux_download.sh> on|off"; exit 1 ;;
esac
[ -f "$TDL" ] || { echo "!! [IIAB] $TDL not found"; exit 1; }

# --- K2GO-544: mirror rotation inside termux_download ---
# termux_download retries one URL only, and samba.org stalls often enough to kill a full build.
# Retry 9 times in total and rotate known mirrors on each retry (3 servers x 3 tries). Termux still
# downloads to its own cache and checks the recipe SHA256 itself; nothing local is reused.
if ! grep -q 'iiab_mirror_url' "$TDL"; then
    { cat << 'MIRROR'
# IIAB K2GO-544: URL for retry number $2 of $1, rotating known mirrors (unknown hosts: unchanged).
iiab_mirror_url() {
	local url="$1" try="$2" path
	case "$url" in
	https://www.samba.org/ftp/*)
		path="${url#https://www.samba.org/ftp/}"
		local -a m=("https://www.samba.org/ftp/$path" "https://download.samba.org/pub/$path" "https://ftp.samba.org/pub/$path")
		echo "${m[$(( try % ${#m[@]} ))]}" ;;
	https://nano-editor.org/dist/*|https://www.nano-editor.org/dist/*)
		# nano-editor.org did not answer for hours (Bins run 9). GNU has the same file.
		local f="${url##*/}"
		local -a m=("$url" "https://ftpmirror.gnu.org/nano/$f" "https://ftp.gnu.org/gnu/nano/$f")
		echo "${m[$(( try % ${#m[@]} ))]}" ;;
	*) echo "$url" ;;
	esac
}

MIRROR
      cat "$TDL"; } > "$TDL.iiab" && mv "$TDL.iiab" "$TDL"
    sed -i 's/^\([[:space:]]*\)local retry=2$/\1local retry=8/' "$TDL"
    sed -i 's/^\([[:space:]]*\)local delay=60$/\1local delay=20/' "$TDL"
    sed -i 's/^\([[:space:]]*\)echo "Retrying #\${try} download \${URL} in \${delay}"$/\1URL="$(iiab_mirror_url "$1" "$try")"\n&/' "$TDL"
fi
grep -q '^iiab_mirror_url() {' "$TDL"                  || { echo "!! [IIAB] termux_download.sh: mirror function not added"; exit 1; }
grep -q 'ftpmirror.gnu.org/nano/' "$TDL"               || { echo "!! [IIAB] termux_download.sh: nano mirror not added"; exit 1; }
grep -q 'local retry=8$' "$TDL"                      || { echo "!! [IIAB] termux_download.sh anchor 'local retry=2' not found"; exit 1; }
grep -q 'URL="$(iiab_mirror_url "$1" "$try")"' "$TDL"  || { echo "!! [IIAB] termux_download.sh anchor 'Retrying #' not found"; exit 1; }

# --- K2GO-622: the K2Go copy after the original host ---
# The upstream function becomes iiab_termux_download. The termux_download of source-copy.sh calls
# it with the original URL, then with the copy URL.
if ! grep -q '^iiab_termux_download() {' "$TDL"; then
    sed -i 's/^termux_download() {$/iiab_termux_download() {/' "$TDL"
    { printf 'IIAB_COPY_BASE=%q\n' "$COPY_BASE"; cat "$SCRIPT_DIR/source-copy.sh"; echo; cat "$TDL"; } > "$TDL.iiab" && mv "$TDL.iiab" "$TDL"
fi
grep -q '^iiab_termux_download() {' "$TDL"             || { echo "!! [IIAB] termux_download.sh anchor 'termux_download() {' not found"; exit 1; }
[ "$(grep -c '^termux_download() {' "$TDL")" = 1 ]     || { echo "!! [IIAB] termux_download.sh: copy fallback not added"; exit 1; }
