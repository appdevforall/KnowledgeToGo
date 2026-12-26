#!/usr/bin/env python3
# K2GO-692: pip of the box reads our page of wheels. A new box gets the line from iiab-android and an installed
# box from the REAL box fixup (tools/box-fixups/04-pip-wheels.sh). Both must name the page that is published.
import configparser
import os
import re
import shutil
import subprocess
import tempfile
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 5))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "04-pip-wheels.sh")
OLD_BOX = "[global]\nextra-index-url=https://iiab.switnet.org/simple\nretries = 5\nresume-retries = 150\n"


def read(*path):
    with open(os.path.join(REPO, *path), encoding="utf-8") as f:
        return f.read()


PAGE = re.search(r"^  PAGE: (\S+)$", read(".github", "workflows", "deps-pip-wheels.yml"), re.M).group(1)


class PipWheels(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root)
        os.mkdir(os.path.join(self.root, "etc"))
        self.conf = os.path.join(self.root, "etc", "pip.conf")

    def fixup(self, text):
        with open(self.conf, "w", newline="\n") as f:
            f.write(text)
        out = subprocess.run(["sh", FIXUP], env={**os.environ, "BOX_ROOT": self.root},
                             capture_output=True, text=True, check=True).stdout.strip()
        with open(self.conf) as f:
            return out, f.read()

    def test_new_box_and_script_name_the_published_page(self):
        block = re.search(r"cat << EOF > /etc/pip\.conf\n(.*?)EOF\n", read("iiab-android"), re.S).group(1)
        new_box = configparser.ConfigParser()
        new_box.read_string(block)
        self.assertEqual(PAGE, new_box["global"]["find-links"])
        self.assertEqual("true", new_box["global"]["prefer-binary"])
        self.assertIn("PAGE-" + PAGE + "}", read("tools", "pip-wheels", "run.sh"))

    def test_installed_box_gets_the_page_one_time(self):
        out, text = self.fixup(OLD_BOX)
        self.assertEqual("CHANGED", out)
        conf = configparser.ConfigParser()   # strict: a key that is there two times is an error
        conf.read_string(text)
        self.assertEqual(PAGE, conf["global"]["find-links"])
        self.assertEqual("true", conf["global"]["prefer-binary"])
        self.assertEqual("https://iiab.switnet.org/simple", conf["global"]["extra-index-url"])
        self.assertEqual("150", conf["global"]["resume-retries"])
        self.assertEqual(("APPLIED", text), self.fixup(text))

    def test_the_box_keeps_its_own_prefer_binary(self):
        out, text = self.fixup(OLD_BOX + "prefer-binary = false\n")
        self.assertEqual("CHANGED", out)
        conf = configparser.ConfigParser()
        conf.read_string(text)
        self.assertEqual("false", conf["global"]["prefer-binary"])

    def test_a_file_that_does_not_fit_stays_as_it_is(self):
        for text in ("[global]\nfind-links = /mine\n", "retries = 5\n"):
            out, after = self.fixup(text)
            self.assertTrue(out.startswith("NOT-APPLICABLE"), out)
            self.assertEqual(text, after)


if __name__ == "__main__":
    unittest.main()
