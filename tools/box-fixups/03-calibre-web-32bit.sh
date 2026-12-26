#!/bin/sh
# Box fixup 03 (K2GO-692, ADR-K2GO-651): the Calibre-Web role of the box installs what a 32-bit box
# needs (libffi-dev, QuickJS). It is the carry patch of the bake, so there is no second copy.
#
# The change has its effect at the next install of Calibre-Web. It installs no package by itself.
set -u

PATCH="$(dirname "$0")/../upstream-patches/patches/0015-calibre-web-32bit.patch"
BOX_ROOT="${BOX_ROOT:-}/opt/iiab/iiab"
TARGET="roles/calibre-web/tasks/install.yml"
MISSING="no Calibre-Web role on this box"
. "$(dirname "$0")/patch-fixup.sh"
