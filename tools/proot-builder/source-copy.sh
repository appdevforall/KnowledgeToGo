# K2GO-622: the K2Go copy of the termux sources on R2, found by the SHA-256 of each file.
# patch-termux-download.sh puts these functions into termux_download.sh, after a line that sets
# IIAB_COPY_BASE (empty = original hosts only). The mirror job uses iiab_copy_key.
# Test: test-source-copy.sh.

# R2 key of the copy of URL $1 with SHA-256 $2: the last part of the URL path, with no query.
iiab_copy_key() {
	local path="${1%%[?#]*}"
	echo "upstream/termux-src/$2/${path##*/}"
}

# URL of the copy. Nothing when there is no copy base, or no SHA-256 to check the copy with.
iiab_copy_url() {
	[ -n "${IIAB_COPY_BASE:-}" ] && [[ "${2:-}" =~ ^[0-9a-f]{64}$ ]] || return 0
	echo "$IIAB_COPY_BASE/$(iiab_copy_key "$1" "$2")"
}

# The original URL first (with the K2GO-544 mirror rotation), then the copy. The recipe SHA-256
# check of iiab_termux_download applies to both. sources.tsv lists each source of the build;
# copies.tsv lists each source that came from the copy.
termux_download() {
	local copy dir="${TERMUX_SCRIPTDIR:-.}/output/iiab-sources"
	mkdir -p "$dir"
	printf '%s\t%s\t%s\n' "${TERMUX_PKG_NAME:-unnamed}" "$1" "${3:-}" >> "$dir/sources.tsv"
	iiab_termux_download "$@" && return 0
	copy="$(iiab_copy_url "$1" "${3:-}")"
	[ -n "$copy" ] || return 1
	echo "IIAB K2GO-622: $1 failed. Trying the K2Go copy $copy"
	iiab_termux_download "$copy" "$2" "$3" || return 1
	printf '%s\t%s\t%s\n' "${TERMUX_PKG_NAME:-unnamed}" "$1" "$copy" >> "$dir/copies.tsv"
}
