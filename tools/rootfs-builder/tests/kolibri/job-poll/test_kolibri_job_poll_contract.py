#!/usr/bin/env python3
# Contract test (K2GO-651): the Kolibri job checker polls every 2 s on the box, not every 0.2 s.
#
# The poll queries job_storage.sqlite3 at each tick, also with no job queued; under PRoot that is
# the main idle CPU cost of Kolibri. The kolibri role takes the newest Kolibri from the Learning
# Equality apt repo, so a new Kolibri can move the patched line. This test applies the REAL patch
# (KOLIBRI_JOB_POLL_PATCH, from the patched iiab tree) to the REAL worker.py of the package that
# the bake installs (KOLIBRI_WORKER_PY), and checks that the patched role applies it
# (KOLIBRI_INSTALL_YML). The pre-build workflow sets the three vars. KOLIBRI_WORKER_PY unset = SKIP;
# with it set, a missing patch or role file is a failure.
import os
import re
import shutil
import subprocess
import sys
import tempfile

WORKER_REL = "usr/lib/python3/dist-packages/kolibri/core/tasks/worker.py"
PATCH_NAME = "kolibri-01-job-check-interval.patch"

paths = {k: os.environ.get(k, "") for k in ("KOLIBRI_WORKER_PY", "KOLIBRI_JOB_POLL_PATCH", "KOLIBRI_INSTALL_YML")}
if not paths["KOLIBRI_WORKER_PY"]:
    print("SKIP test_kolibri_job_poll_contract: set KOLIBRI_WORKER_PY, KOLIBRI_JOB_POLL_PATCH, KOLIBRI_INSTALL_YML")
    sys.exit(0)
missing = [k + "=" + (p or "(unset)") for k, p in paths.items() if not (p and os.path.isfile(p))]
if missing:
    print("KOLIBRI JOB POLL CONTRACT: file not found: " + ", ".join(missing))
    sys.exit(1)

errors = []

with open(paths["KOLIBRI_INSTALL_YML"], encoding="utf-8") as handle:
    role = handle.read()
if not re.search(r"patch -p1 -d / < .*\$p", role) or PATCH_NAME not in role:
    errors.append("roles/kolibri/tasks/install.yml does not apply " + PATCH_NAME)

root = tempfile.mkdtemp(prefix="k2go-kolibri-")
try:
    target = os.path.join(root, WORKER_REL)
    os.makedirs(os.path.dirname(target))
    shutil.copyfile(paths["KOLIBRI_WORKER_PY"], target)
    with open(paths["KOLIBRI_JOB_POLL_PATCH"], "rb") as patch_file:
        run = subprocess.run(["patch", "-p1", "-d", root, "--forward"], stdin=patch_file,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if run.returncode != 0:
        errors.append("the patch does not apply to the worker.py of the baked Kolibri:\n"
                      + run.stdout.decode("utf-8", "replace"))
    else:
        with open(target, encoding="utf-8") as handle:
            src = handle.read()
        if not re.search(r'thread_name="JOBCHECKER",\s*wait_between_runs=2\b', src):
            errors.append("after the patch, the JOBCHECKER thread does not wait 2 s")
        if re.search(r"wait_between_runs=0\.2\b", src):
            errors.append("after the patch, worker.py still has a 0.2 s poll")
finally:
    shutil.rmtree(root, ignore_errors=True)

if errors:
    print("KOLIBRI JOB POLL CONTRACT DRIFT:")
    for e in errors:
        print("  " + e)
    print("Kolibri would poll job_storage.sqlite3 every 0.2 s again (idle CPU, K2GO-651).")
    print("Regenerate tools/upstream-patches/overlays/roles/proot_services/files/" + PATCH_NAME)
    sys.exit(1)

print("OK test_kolibri_job_poll_contract")
