#!/usr/bin/env python3
# Contract test (K2GO-685): the Kiwix service makes its library again when the installed kiwix-tools
# finds no book in it. The role takes the newest kiwix-tools, and a new release can change the format
# (3.8 writes XML, 4.0 writes OPDS).
#
# It runs the REAL box fixup (tools/box-fixups/02-kiwix-library-check.sh) on the REAL service file of
# the bake, then the check_library step of that file with the REAL kiwix-manage of the bake, for each
# state of the library. KIWIX_SERVE or KIWIX_DEFAULTS_YML unset = SKIP; set but missing = failure.
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", "..", ".."))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "02-kiwix-library-check.sh")
SERVICE_REL = "usr/local/pdsm/services-available/kiwix"

KIWIX_SERVE = os.environ.get("KIWIX_SERVE", "")
DEFAULTS = os.environ.get("KIWIX_DEFAULTS_YML", "")
if not KIWIX_SERVE or not DEFAULTS:
    print("SKIP test_kiwix_library_check: set KIWIX_SERVE and KIWIX_DEFAULTS_YML")
    sys.exit(0)
ROLES = os.path.normpath(os.path.join(os.path.dirname(DEFAULTS), "..", ".."))
SERVICE = os.path.join(ROLES, "proot_services", "files", "pdsm", "usr_local_pdsm", "services-available", "kiwix")
TEST_ZIM = os.path.join(ROLES, "kiwix", "files", "test.zim")
MANAGE = os.path.join(os.path.dirname(KIWIX_SERVE), "kiwix-manage")

XML_NO_BOOK = '<?xml version="1.0" encoding="UTF-8"?>\n<library version="20110515">\n</library>\n'
OPDS_NO_BOOK = ('<?xml version="1.0" encoding="UTF-8"?>\n<feed xmlns="http://www.w3.org/2005/Atom">\n'
                "<id>0</id><title>Library</title>\n</feed>\n")


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def write(path, text):
    with open(path, "w", encoding="utf-8") as handle:
        handle.write(text)


class KiwixLibraryCheckTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="k2go-kiwix-lib-")
        self.addCleanup(shutil.rmtree, self.root, True)
        self.service = os.path.join(self.root, SERVICE_REL)
        self.library = os.path.join(self.root, "library", "zims", "library.xml")
        self.content = os.path.join(self.root, "library", "zims", "content")
        os.makedirs(self.content)

    def fixup(self):
        run = subprocess.run(["sh", FIXUP], env=dict(os.environ, BOX_ROOT=self.root), text=True,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(run.returncode, 0, run.stdout)
        return run.stdout.strip()

    def install_service(self):
        os.makedirs(os.path.dirname(self.service))
        shutil.copyfile(SERVICE, self.service)
        os.chmod(self.service, 0o755)
        self.assertEqual(self.fixup(), "CHANGED")

    def add_zim(self, name):
        shutil.copyfile(TEST_ZIM, os.path.join(self.content, name))

    def check_library(self, manage=None):
        """Run only the check of the service file, with the paths of this test."""
        text = read(self.service)
        for old, new in (('KIWIX_BIN="/opt/iiab/kiwix/bin/kiwix-serve"', 'KIWIX_BIN="%s"' % KIWIX_SERVE),
                         ('KIWIX_LIBRARY="/library/zims/library.xml"', 'KIWIX_LIBRARY="%s"' % self.library)):
            self.assertEqual(text.count(old), 1, old)
            text = text.replace(old, new)
        head, found, _ = text.partition('\ncase "$1" in\n')
        self.assertTrue(found, "the service file has no command switch")
        if manage:
            head = head.replace('manage="${KIWIX_BIN%/*}/kiwix-manage"', 'manage="%s"' % manage)
            self.assertIn(manage, head)
        run = subprocess.run(["sh", "-c", head + "\ncheck_library\n"], text=True, timeout=60,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return run.stdout.strip()

    def paths(self):
        show = subprocess.run([MANAGE, self.library, "show"], capture_output=True, text=True, timeout=60)
        return [line.split(":", 1)[1].strip() for line in show.stdout.splitlines() if line.startswith("path:")]

    def test_the_fixup_results(self):
        self.assertTrue(self.fixup().startswith("NOT-APPLICABLE"))
        self.install_service()
        self.assertEqual(self.fixup(), "APPLIED")
        self.assertTrue(os.access(self.service, os.X_OK), "pdsm runs only an executable service file")

    def test_the_start_checks_the_library_before_the_server(self):
        self.install_service()
        start = read(self.service).partition("\nstart() {\n")[2].partition("\n}\n")[0]
        self.assertIn("\n  check_library\n", start)
        self.assertLess(start.index("\n  check_library\n"), start.index('"$KIWIX_BIN"'))

    def test_a_library_with_no_book_is_made_again(self):
        self.install_service()
        self.add_zim("one.zim")
        states = {"missing": None, "empty": "", "damaged": "<library", "XML": XML_NO_BOOK, "OPDS": OPDS_NO_BOOK}
        for name, text in states.items():
            with self.subTest(library=name):
                if os.path.exists(self.library):
                    os.remove(self.library)
                if text is not None:
                    write(self.library, text)
                self.assertIn("made it again", self.check_library())
                self.assertEqual([os.path.basename(p) for p in self.paths()], ["one.zim"])
                self.assertEqual(self.check_library(), "", "the second start must change nothing")
                self.assertEqual(sorted(os.listdir(os.path.dirname(self.library))), ["content", "library.xml"])

    def test_a_good_library_stays_as_it_is(self):
        self.install_service()
        self.add_zim("one.zim")
        subprocess.run([MANAGE, self.library, "add", os.path.join(self.content, "one.zim")], check=True, timeout=60)
        before = read(self.library)
        self.assertEqual(self.check_library(), "")
        self.assertEqual(read(self.library), before)

    def test_a_damaged_zim_does_not_hide_the_others(self):
        self.install_service()
        write(os.path.join(self.content, "a-damaged.zim"), "not a ZIM")
        self.add_zim("one.zim")
        log = self.check_library()
        self.assertIn("made it again", log)
        self.assertIn("cannot read it: a-damaged.zim", log)
        self.assertNotIn("one.zim", log)
        self.assertEqual([os.path.basename(p) for p in self.paths()], ["one.zim"])

    def test_a_newer_library_is_not_overwritten(self):
        # A ZIM arrives during the rebuild, and iiab-make-kiwix-lib writes the list with it.
        self.install_service()
        self.add_zim("one.zim")
        write(self.library, "")
        late = os.path.join(self.root, "late.zim")
        shutil.copyfile(TEST_ZIM, late)
        wrapper = os.path.join(self.root, "manage")
        write(wrapper, """#!/bin/sh
"{0}" "$@"
rc=$?
if [ "$2" = add ]; then
  "{0}" "{1}.tmp" add "{2}" >/dev/null && mv -f "{1}.tmp" "{1}"
fi
exit $rc
""".format(MANAGE, self.library, late))
        os.chmod(wrapper, 0o755)
        self.assertEqual(self.check_library(wrapper), "")
        self.assertEqual([os.path.basename(p) for p in self.paths()], ["late.zim"])
        self.assertEqual(sorted(os.listdir(os.path.dirname(self.library))), ["content", "library.xml"])

    def test_with_no_zim_the_library_stays(self):
        self.install_service()
        write(self.library, XML_NO_BOOK)
        self.assertEqual(self.check_library(), "")
        self.assertEqual(read(self.library), XML_NO_BOOK)


if __name__ == "__main__":
    unittest.main()
