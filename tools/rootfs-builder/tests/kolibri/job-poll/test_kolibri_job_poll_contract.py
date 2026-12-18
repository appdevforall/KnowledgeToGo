#!/usr/bin/env python3
# Contract test (K2GO-651): the Kolibri job checker polls every 2 s on the box, not every 0.2 s.
#
# The poll queries job_storage.sqlite3 at each tick, also with no job queued; under PRoot that is
# the main idle CPU cost of Kolibri. The kolibri role takes the newest Kolibri from the Learning
# Equality apt repo, so a new Kolibri can move the patched line. This test runs the REAL box fixup
# (tools/box-fixups/01-kolibri-job-poll.sh) on a copy of the REAL worker.py of the package that
# the bake installs (KOLIBRI_WORKER_PY, set by the pre-build workflow). It checks the three results
# (ADR-K2GO-651): CHANGED on the package file, APPLIED on a second run, NOT-APPLICABLE with no
# Kolibri. KOLIBRI_WORKER_PY unset = SKIP; set but missing = failure.
import os
import re
import shutil
import subprocess
import sys
import tempfile

WORKER_REL = "usr/lib/python3/dist-packages/kolibri/core/tasks/worker.py"
REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", "..", ".."))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "01-kolibri-job-poll.sh")

worker = os.environ.get("KOLIBRI_WORKER_PY", "")
if not worker:
    print("SKIP test_kolibri_job_poll_contract: set KOLIBRI_WORKER_PY")
    sys.exit(0)
missing = [p for p in (worker, FIXUP) if not os.path.isfile(p)]
if missing:
    print("KOLIBRI JOB POLL CONTRACT: file not found: " + ", ".join(missing))
    sys.exit(1)


def run_fixup(root):
    run = subprocess.run(["sh", FIXUP], env=dict(os.environ, BOX_ROOT=root),
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    return run.returncode, run.stdout.decode("utf-8", "replace").strip()


errors = []
root = tempfile.mkdtemp(prefix="k2go-kolibri-")
try:
    rc, out = run_fixup(root)
    if rc != 0 or not out.startswith("NOT-APPLICABLE"):
        errors.append("with no Kolibri, the fixup gave rc=%d %r, not NOT-APPLICABLE" % (rc, out))

    target = os.path.join(root, WORKER_REL)
    os.makedirs(os.path.dirname(target))
    shutil.copyfile(worker, target)
    rc, out = run_fixup(root)
    if rc != 0 or out != "CHANGED":
        errors.append("on the worker.py of the baked Kolibri, the fixup gave rc=%d %r, not CHANGED" % (rc, out))
    else:
        with open(target, encoding="utf-8") as handle:
            src = handle.read()
        if not re.search(r'thread_name="JOBCHECKER",\s*wait_between_runs=2\b', src):
            errors.append("after the fixup, the JOBCHECKER thread does not wait 2 s")
        if re.search(r"wait_between_runs=0\.2\b", src):
            errors.append("after the fixup, worker.py still has a 0.2 s poll")
        rc, out = run_fixup(root)
        if rc != 0 or out != "APPLIED":
            errors.append("on a second run, the fixup gave rc=%d %r, not APPLIED" % (rc, out))
finally:
    shutil.rmtree(root, ignore_errors=True)

if errors:
    print("KOLIBRI JOB POLL CONTRACT DRIFT:")
    for e in errors:
        print("  " + e)
    print("Kolibri would poll job_storage.sqlite3 every 0.2 s again (idle CPU, K2GO-651).")
    print("Regenerate tools/box-fixups/01-kolibri-job-poll.patch")
    sys.exit(1)

print("OK test_kolibri_job_poll_contract")
