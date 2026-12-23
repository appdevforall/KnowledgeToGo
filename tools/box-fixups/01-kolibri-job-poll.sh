#!/bin/sh
# Box fixup 01 (K2GO-651, ADR-K2GO-651): the Kolibri job checker polls job_storage.sqlite3 every
# 2 s, not every 0.2 s. Under PRoot the 0.2 s poll is the main idle CPU cost of Kolibri.
#
# Kolibri reads the file when it starts: the change has its effect at the next box start.
set -u

PATCH="$(dirname "$0")/01-kolibri-job-poll.patch"
TARGET="usr/lib/python3/dist-packages/kolibri/core/tasks/worker.py"
MISSING="Kolibri is not installed"
. "$(dirname "$0")/patch-fixup.sh"
