#!/usr/bin/env python3
# K2GO-659: before the bake, the pages of the kiwix-tools release that the bake takes need no new part
# of import.meta, behind our real nginx file. The role takes the newest release, so a new one can
# bring the fault back with no change of ours.
#
# It starts the real kiwix-serve (KIWIX_SERVE) and nginx with static/dashboard/dash-node-nginx.conf and
# the role's own kiwix-nginx.conf.j2, then runs ../../../kiwix_old_engine_check.py, the same check that
# the smoke test runs on the finished image. SKIPs when KIWIX_SERVE or KIWIX_DEFAULTS_YML is unset.
import http.client
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
BUILDER = os.path.normpath(os.path.join(HERE, "..", "..", ".."))
CHECK = os.path.join(BUILDER, "kiwix_old_engine_check.py")
DASH_CONF = os.path.normpath(os.path.join(BUILDER, "..", "..", "static", "dashboard", "dash-node-nginx.conf"))

KIWIX_SERVE = os.environ.get("KIWIX_SERVE", "")
DEFAULTS = os.environ.get("KIWIX_DEFAULTS_YML", "")
if not KIWIX_SERVE or not DEFAULTS:
    print("SKIP test_kiwix_old_engine: set KIWIX_SERVE and KIWIX_DEFAULTS_YML")
    sys.exit(0)
ROLE = os.path.normpath(os.path.join(os.path.dirname(DEFAULTS), ".."))

# The names that dash-node-nginx.conf takes from the kiwix role.
UPSTREAM = "http://127.0.0.1:3000"
ROLE_CONF = "/etc/nginx/conf.d/kiwix-nginx.conf"
REWRITTEN = ("/kiwix/", "/kiwix/viewer", "/kiwix/skin/i18n.js")


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def wait_port(port, process):
    for _ in range(100):
        if process.poll() is not None:
            break
        with socket.socket() as sock:
            if sock.connect_ex(("127.0.0.1", port)) == 0:
                return
        time.sleep(0.1)
    raise AssertionError("no answer on port %d from %s" % (port, process.args[0]))


class KiwixOldEngineTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="k2go-kiwix-")
        os.chmod(cls.tmp, 0o755)    # started by root, nginx serves as another user
        cls.addClassCleanup(shutil.rmtree, cls.tmp, True)
        library = os.path.join(cls.tmp, "library.xml")
        # The kiwix-manage of the same release writes the library, as in the box: the format is its own.
        subprocess.run([os.path.join(os.path.dirname(KIWIX_SERVE), "kiwix-manage"), library, "add",
                        os.path.join(ROLE, "files", "test.zim")], check=True)
        cls.kiwix = free_port()
        cls.start([KIWIX_SERVE, "--port", str(cls.kiwix), "--library", library,
                   "--urlRootLocation=/kiwix/"], cls.kiwix)
        cls.with_kiwix = cls.start_nginx("with", installed=True)
        cls.without_kiwix = cls.start_nginx("without", installed=False)

    @classmethod
    def start(cls, command, port):
        process = subprocess.Popen(command, stdout=subprocess.DEVNULL)
        cls.addClassCleanup(process.wait, 10)
        cls.addClassCleanup(process.terminate)
        wait_port(port, process)

    @classmethod
    def start_nginx(cls, name, installed):
        """nginx with our file as the box has it; only the port and the folder of conf.d change."""
        root, port = os.path.join(cls.tmp, name), free_port()
        os.makedirs(os.path.join(root, "conf.d"))
        upstream, role_conf = "http://127.0.0.1:%d" % cls.kiwix, os.path.join(root, "conf.d", "kiwix-nginx.conf")
        ours = read(DASH_CONF).replace(UPSTREAM, upstream).replace(ROLE_CONF, role_conf)
        with open(os.path.join(root, "conf.d", "dash-node-nginx.conf"), "w", encoding="utf-8") as handle:
            handle.write(ours)
        if installed:
            role = read(os.path.join(ROLE, "templates", "kiwix-nginx.conf.j2"))
            role = re.sub(r"\{\{\s*kiwix_url\s*\}\}", "/kiwix", role)
            role = re.sub(r"\{\{\s*kiwix_nginx_timeout\s*\}\}", "600", role)
            with open(role_conf, "w", encoding="utf-8") as handle:
                handle.write(role.replace(UPSTREAM, upstream))
        temp = "".join("%s_temp_path %s/%s;" % (kind, root, kind)
                       for kind in ("client_body", "proxy", "fastcgi", "uwsgi", "scgi"))
        with open(os.path.join(root, "nginx.conf"), "w", encoding="utf-8") as handle:
            handle.write("daemon off; pid %s/nginx.pid; error_log stderr; events {}\n"
                         "http { access_log off; %s server { listen 127.0.0.1:%d; include %s/conf.d/*; } }\n"
                         % (root, temp, port, root))
        cls.start(["nginx", "-p", root, "-c", os.path.join(root, "nginx.conf")], port)
        return port

    def status(self, port, path, method="GET", headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=20)
        self.addCleanup(connection.close)
        connection.request(method, path, headers=headers or {})
        answer = connection.getresponse()
        answer.read()
        return answer.status, answer.getheader("ETag")

    def check(self, port):
        done = subprocess.run([sys.executable, CHECK, "--base", "http://127.0.0.1:%d" % port],
                              capture_output=True, text=True, timeout=120)
        return done.returncode, done.stdout.strip() + done.stderr.strip()

    def test_the_pages_run_in_an_old_engine(self):
        code, text = self.check(self.with_kiwix)
        self.assertEqual(code, 0, text)

    def test_the_check_sees_the_fault_without_our_rewrite(self):
        # Kiwix with no nginx in front. The day Kiwix repairs its page, this warns and does not stop a bake.
        code, text = self.check(self.kiwix)
        if "import.meta" not in text:
            print("::warning::Kiwix needs no rewrite now: remove the three "
                  "/kiwix locations of dash-node-nginx.conf (K2GO-659)")
            self.skipTest("the fault is gone upstream")
        self.assertEqual(code, 1, text)

    def test_the_rule_for_a_script(self):
        sys.path.insert(0, BUILDER)
        from kiwix_old_engine_check import NEW_META
        for old in ("new URL(p,import.meta.url).href", "import(`./x.js`)", "const meta = 1"):
            self.assertIsNone(NEW_META.search(old), old)
        for new in ("import.meta.resolve(`./a`)", "import.meta.dirname", "const m = import.meta;"):
            self.assertIsNotNone(NEW_META.search(new), new)

    def test_a_browser_with_the_old_page_gets_the_new_one(self):
        # The old page names the old script, which the browser keeps for a year: a 304 would keep both.
        for page in ("/kiwix/", "/kiwix/viewer"):
            tag = self.status(self.kiwix, page)[1]
            self.assertTrue(tag, page)
            self.assertEqual(self.status(self.with_kiwix, page, headers={"If-None-Match": tag})[0], 200, page)

    def test_a_box_without_kiwix_still_says_not_found(self):
        # The home page hides the card, and service-heal does not restart kiwix, on a 404.
        for path in REWRITTEN:
            self.assertEqual(self.status(self.without_kiwix, path, "HEAD")[0], 404, path)
            self.assertEqual(self.status(self.with_kiwix, path, "HEAD")[0], 200, path)

    def test_the_role_still_has_the_names_that_our_file_uses(self):
        self.assertIn('dest: "{{ nginx_conf_dir }}/kiwix-nginx.conf"', read(os.path.join(ROLE, "tasks", "nginx.yml")))
        self.assertIn("proxy_pass " + UPSTREAM + ";", read(os.path.join(ROLE, "templates", "kiwix-nginx.conf.j2")))
        self.assertRegex(read(DEFAULTS), r"(?m)^kiwix_url:\s*/kiwix\s*$")


if __name__ == "__main__":
    unittest.main()
