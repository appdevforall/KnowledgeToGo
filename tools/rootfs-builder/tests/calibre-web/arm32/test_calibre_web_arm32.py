#!/usr/bin/env python3
# Contract test (K2GO-692): the 32-bit change (packages, QuickJS, curl_cffi) fits the REAL Calibre-Web role and
# service file that the bake uses. It runs the REAL box fixup (tools/box-fixups/03-calibre-web-32bit.sh), which applies
# the carry patch of the bake. The workflow patches its role before the tests, so the test accepts
# the role with and without the patch. KIWIX_DEFAULTS_YML (it names the roles) unset = SKIP.
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", "..", ".."))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "03-calibre-web-32bit.sh")
ROLES_REL = "opt/iiab/iiab/roles"
ROLE = "calibre-web/tasks/install.yml"
SERVICE = "proot_services/files/pdsm/usr_local_pdsm/services-available/calibre-web"

DEFAULTS = os.environ.get("KIWIX_DEFAULTS_YML", "")
if not DEFAULTS:
    print("SKIP test_calibre_web_arm32: set KIWIX_DEFAULTS_YML")
    sys.exit(0)
ROLES = os.path.normpath(os.path.join(os.path.dirname(DEFAULTS), "..", ".."))


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


class CalibreWebArm32Test(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="k2go-cw-arm32-")
        self.addCleanup(shutil.rmtree, self.root, True)

    def box(self, rel):
        path = os.path.join(self.root, ROLES_REL, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        return path

    def fixup(self):
        run = subprocess.run(["sh", FIXUP], env=dict(os.environ, BOX_ROOT=self.root), text=True,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(run.returncode, 0, run.stdout)
        return run.stdout.strip()

    def real_role(self):
        for rel in (ROLE, SERVICE):
            shutil.copyfile(os.path.join(ROLES, rel), self.box(rel))
        self.assertIn(self.fixup(), ("CHANGED", "APPLIED"))

    def options_of_the_service(self, with_qjs):
        """The value that the service gives to Calibre-Web: run the file up to its functions."""
        tools = os.path.join(self.root, "bin")
        os.makedirs(tools, exist_ok=True)
        if with_qjs:
            with open(os.path.join(tools, "qjs"), "w", encoding="utf-8") as handle:
                handle.write("#!/bin/sh\n")
            os.chmod(os.path.join(tools, "qjs"), 0o755)
        head, found, _ = read(self.box(SERVICE)).partition("\nrunning() {")
        self.assertTrue(found, "the service file has no running()")
        script = 'PATH=bin\n%s\necho "[$YT_DLP_EXTRA_OPTIONS]"\n' % head
        env = {key: value for key, value in os.environ.items() if key != "YT_DLP_EXTRA_OPTIONS"}
        run = subprocess.run([shutil.which("sh"), "-c", script], env=env, cwd=self.root, text=True,
                             capture_output=True)
        return run.stdout.strip()

    def test_no_role(self):
        self.assertTrue(self.fixup().startswith("NOT-APPLICABLE"))

    def test_a_role_that_does_not_fit_stays_as_it_is(self):
        shutil.copyfile(os.path.join(ROLES, SERVICE), self.box(SERVICE))
        with open(self.box(ROLE), "w", encoding="utf-8") as handle:
            handle.write("- name: another role\n")
        self.assertTrue(self.fixup().startswith("NOT-APPLICABLE"))
        self.assertEqual(read(self.box(ROLE)), "- name: another role\n")
        self.assertEqual(read(self.box(SERVICE)), read(os.path.join(ROLES, SERVICE)))

    def test_the_real_role_gets_the_packages_once(self):
        self.real_role()
        self.assertEqual(self.fixup(), "APPLIED")
        for once in ("      - libffi-dev\n", "      - quickjs\n", "k2go-no-curl-cffi.pth"):
            self.assertEqual(read(self.box(ROLE)).count(once), 1, once)

    def test_curl_cffi_is_hidden_after_pip_makes_the_venv(self):
        self.real_role()
        role = read(self.box(ROLE))
        self.assertGreater(role.index("K2Go: hide curl_cffi"), role.index("- name: Download Calibre-Web dependencies"))
        line = re.search(r'echo "(import sys; [^"]+)" > ', role).group(1)
        site = os.path.join(self.root, "site")
        os.makedirs(os.path.join(site, "curl_cffi"))
        open(os.path.join(site, "curl_cffi", "__init__.py"), "w").close()
        code = "import site, sys; site.addsitedir(sys.argv[1]); import curl_cffi"
        self.assertEqual(subprocess.run([sys.executable, "-c", code, site]).returncode, 0)
        with open(os.path.join(site, "k2go-no-curl-cffi.pth"), "w", encoding="utf-8") as handle:
            handle.write(line + "\n")
        run = subprocess.run([sys.executable, "-c", code, site], text=True, capture_output=True)
        self.assertIn("ModuleNotFoundError", run.stderr)

    def test_the_service_turns_quickjs_on_only_when_it_is_installed(self):
        self.real_role()
        self.assertEqual(self.options_of_the_service(with_qjs=False), "[]")
        self.assertEqual(self.options_of_the_service(with_qjs=True), "[--js-runtimes=quickjs]")

    def test_the_role_installs_the_service_file_that_has_the_change(self):
        # The role copies its service file over the installed one, so a change of only the installed
        # file does not stay.
        self.real_role()
        self.assertIn("src: roles/" + SERVICE, read(self.box(ROLE)))


if __name__ == "__main__":
    unittest.main()
