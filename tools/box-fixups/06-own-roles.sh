#!/bin/sh
# Box fixup 06 (K2GO-668, ADR-K2GO-651): the roles that K2Go adds to IIAB live in the K2Go clone: a whole role
# in static/<role> (phyphox), or in tools/upstream-patches/overlays/roles/<role> (code_addons, code_assets,
# conex_core). A dash-node update brings that clone up to date. `runrole` reads the roles from the IIAB tree.
# So each K2Go role in the IIAB tree is a link to its folder in the clone: one source, and a dash-node update
# gives the box the current roles, also a role that its image does not have.
# A K2Go role is a folder of those two places with tasks/main.yml that the IIAB git checkout does not track. A
# partial overlay (calibre-web) and a role of IIAB are not changed.
set -u

CLONE="${K2GO_CLONE_DIR:-/opt/iiab-android}"
IIAB="${IIAB_DIR:-/opt/iiab/iiab}"
[ -d "$CLONE/static" ] || { echo "NOT-APPLICABLE: no K2Go clone"; exit 0; }
[ -d "$IIAB/roles" ] || { echo "NOT-APPLICABLE: no IIAB tree"; exit 0; }
command -v git >/dev/null 2>&1 || { echo "NOT-APPLICABLE: no git"; exit 0; }
git -C "$IIAB" rev-parse --git-dir >/dev/null 2>&1 || { echo "NOT-APPLICABLE: the IIAB tree is not a git checkout"; exit 0; }
# One read of the index: the role folders that IIAB itself has.
iiab_roles="$(git -C "$IIAB" ls-files -- roles | cut -d/ -f2 | sort -u)"

result="NOT-APPLICABLE: no K2Go role"
for dir in "$CLONE"/static/* "$CLONE"/tools/upstream-patches/overlays/roles/*; do
  role="$(basename "$dir")"
  [ -f "$dir/tasks/main.yml" ] || continue
  if printf '%s\n' "$iiab_roles" | grep -qxF "$role"; then continue; fi
  dst="$IIAB/roles/$role"
  want="$(realpath -m --relative-to="$IIAB/roles" "$dir")" || { echo "FAILED: no path to $role"; exit 1; }
  if [ -L "$dst" ] && [ "$(readlink "$dst")" = "$want" ]; then
    [ "$result" = "CHANGED" ] || result="APPLIED"
    continue
  fi
  # Make the new link first, then swap: a stop between two steps leaves no role folder at most, and the next
  # update makes the link.
  tmp="$IIAB/roles/.$role.k2go-new"
  old="$IIAB/roles/.$role.k2go-old"
  rm -rf "$tmp" "$old"
  ln -s "$want" "$tmp" || { echo "FAILED: cannot link $role"; exit 1; }
  if [ -e "$dst" ] || [ -L "$dst" ]; then
    mv "$dst" "$old" || { rm -f "$tmp"; echo "FAILED: cannot move the old $role"; exit 1; }
  fi
  if ! mv "$tmp" "$dst"; then
    [ -e "$old" ] || [ -L "$old" ] && mv "$old" "$dst"
    rm -f "$tmp"
    echo "FAILED: cannot put the link of $role"
    exit 1
  fi
  rm -rf "$old"
  result="CHANGED"
done
echo "$result"
