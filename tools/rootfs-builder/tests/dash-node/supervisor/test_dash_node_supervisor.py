#!/usr/bin/env python3
# K2GO-692: `pdsm stop` ends dash-node also after an update. The update script ignores TERM while it swaps the
# files. A dash-node supervisor that inherits that never ends, and starts dash-node again 2 s after each stop.
# It runs the REAL service (static/pdsm/dash-node), the REAL restart function of tools/rebuild-dashboard.sh and
# the REAL box fixup 05, with a fake `node` that only sleeps.
import os
import re
import shutil
import signal
import subprocess
import tempfile
import time
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 5))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "05-dash-node-supervisor.sh")
ENTRY = f"dist/server-test-{os.getpid()}.js"   # its own name: a real dash-node can run on this machine

SUPERVISOR = r'^sh -c while :; do node "\$ENTRY"'


def read(*path):
    with open(os.path.join(REPO, *path), encoding="utf-8") as f:
        return f.read()


def pids(pattern):
    return [int(p) for p in subprocess.run(["pgrep", "-f", pattern], capture_output=True, text=True).stdout.split()]


@unittest.skipUnless(os.path.isdir("/proc/self"), "needs /proc")
class DashNodeSupervisor(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root, True)
        self.addCleanup(self.kill_all)
        os.makedirs(self.path("var", "run"))
        # TERM ends the real node, also when its parent ignores TERM
        self.write("node", "#!/usr/bin/env python3\nimport signal\n"
                           "signal.signal(signal.SIGTERM, signal.SIG_DFL)\nsignal.pause()\n")
        service = read("static", "pdsm", "dash-node")
        for name, value in (("APP_DIR", self.root), ("ENTRY", ENTRY), ("LOGFILE", self.path("log")),
                            ("SUP_PIDFILE", self.path("var", "run", "dash-node.sup.pid"))):
            service, n = re.subn(rf'^{name}=".*"$', f'{name}="{value}"', service, flags=re.M)
            self.assertEqual(1, n, name)
        self.write("pdsm-dash-node", service)
        self.write("pdsm", '#!/bin/sh\nexec sh "$(dirname "$0")/pdsm-$2" "$1"\n')
        self.env = {**os.environ, "PATH": self.root + ":" + os.environ["PATH"], "PDSM": self.path("pdsm")}

    def path(self, *p):
        return os.path.join(self.root, *p)

    def write(self, name, text):
        with open(self.path(name), "w", newline="\n") as f:
            f.write(text)
        os.chmod(self.path(name), 0o755)

    def sh(self, script):
        return subprocess.run(["sh", "-c", script], env=self.env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                              text=True, check=True).stdout.strip()

    def supervisor(self):
        with open(self.path("var", "run", "dash-node.sup.pid")) as f:
            return int(f.read())

    def kill_all(self):
        for pid in getattr(self, "seen", []) + pids("node " + ENTRY):
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass

    def restart(self, command):
        # as step 4 of the update script does it
        self.sh(f"trap '' INT TERM; {command}")
        self.seen = [self.supervisor()]
        self.assertTrue(pids("node " + ENTRY))

    def stays_stopped(self):
        self.sh("pdsm stop dash-node || true")   # 1 when the server is back before the check
        time.sleep(3)   # the supervisor starts the server again after 2 s
        return not pids("node " + ENTRY)

    def test_the_update_script_starts_a_supervisor_that_stops(self):
        script = read("tools", "rebuild-dashboard.sh")
        function = re.search(r"^restart_dash_node\(\) .*$", script, re.M).group(0)
        self.assertEqual(1, script.count("pdsm restart dash-node )"))
        self.assertNotRegex(script, r"(?m)^\s*/usr/local/bin/pdsm restart dash-node")
        self.restart(f"LOG=/dev/null; {function.replace('/usr/local/bin/', '')}; restart_dash_node")
        self.assertEqual("APPLIED", self.sh(f'sh "{FIXUP}"'))
        self.assertTrue(self.stays_stopped())

    def test_the_fixup_replaces_the_supervisor_of_an_old_update_script(self):
        self.restart("pdsm restart dash-node")
        self.assertFalse(self.stays_stopped(), "the fault does not show: this test proves nothing")
        self.kill_all()
        self.restart("pdsm restart dash-node")
        old = self.supervisor()
        self.assertEqual("CHANGED", self.sh(f"trap '' INT TERM; sh \"{FIXUP}\""))
        self.seen.append(self.supervisor())
        self.assertNotEqual(old, self.supervisor())
        for pid in pids("node " + ENTRY):
            os.kill(pid, signal.SIGKILL)
        time.sleep(4)
        self.assertTrue(pids("node " + ENTRY), "a crash of the server must be repaired")
        self.assertEqual("APPLIED", self.sh(f'sh "{FIXUP}"'))
        self.assertTrue(self.stays_stopped())

    def test_the_fixup_starts_dash_node_when_the_restart_starts_nothing(self):
        if pids(SUPERVISOR):
            self.skipTest("a real dash-node runs here")
        self.write("pdsm-lost", '#!/bin/sh\n[ "$1" = restart ] || exec pdsm "$@"\npdsm stop "$2"\nexit 0\n')
        self.env["PDSM"] = self.path("pdsm-lost")
        self.restart("pdsm restart dash-node")
        self.assertEqual("CHANGED", self.sh(f"trap '' INT TERM; sh \"{FIXUP}\""))
        self.seen.append(self.supervisor())
        self.assertTrue(pids("node " + ENTRY))
        self.assertTrue(self.stays_stopped())

    def test_no_supervisor(self):
        if pids(SUPERVISOR):
            self.skipTest("a real dash-node runs here")
        self.assertTrue(self.sh(f'sh "{FIXUP}"').startswith("NOT-APPLICABLE"))


if __name__ == "__main__":
    unittest.main()
