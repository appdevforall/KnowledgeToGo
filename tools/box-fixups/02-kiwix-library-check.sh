#!/bin/sh
# Box fixup 02 (K2GO-685, ADR-K2GO-651): the Kiwix service makes its library again at the start
# when the installed kiwix-tools finds no book in it (a change of version can change the format).
#
# The change has its effect at the next start of the Kiwix service.
set -u

PATCH="$(dirname "$0")/02-kiwix-library-check.patch"
TARGET="usr/local/pdsm/services-available/kiwix"
MISSING="no Kiwix service on this box"
. "$(dirname "$0")/patch-fixup.sh"
