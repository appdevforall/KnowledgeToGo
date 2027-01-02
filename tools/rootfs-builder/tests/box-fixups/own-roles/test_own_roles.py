#!/usr/bin/env python3
# K2GO-668: each role that K2Go adds to IIAB is a link from the IIAB tree to its folder in the K2Go clone, so a
# dash-node update gives the box the current role, also a role that the image of the box does not have.
# It runs the REAL box fixup 06 and the REAL overlay applier on a small IIAB git checkout and a small clone.
import os
import shutil
import subprocess
import tempfile
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), *[".."] * 5))
FIXUP = os.path.join(REPO, "tools", "box-fixups", "06-own-roles.sh")
APPLIER = os.path.join(REPO, "tools", "upstream-patches", "apply-upstream-patches.sh")


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", newline="\n") as f:
        f.write(text)


class OwnRoles(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root, True)
        self.clone = os.path.join(self.root, "opt", "iiab-android")
        self.iiab = os.path.join(self.root, "opt", "iiab", "iiab")
        self.src = os.path.join(self.clone, "tools", "upstream-patches", "overlays", "roles")
        self.static = os.path.join(self.clone, "static")
        # The clone: a whole role in static/, a role in the overlays, one partial overlay of an IIAB role, and
        # code in static/ that is not a role.
        write(os.path.join(self.static, "phyphox", "tasks", "main.yml"), "- name: phyphox v2\n")
        write(os.path.join(self.static, "conex-core", "server.py"), "# not a role\n")
        write(os.path.join(self.src, "code_addons", "tasks", "main.yml"), "- name: addons v2\n")
        write(os.path.join(self.src, "calibre-web", "files", "k2go", "k2go_ingest.py"), "# ingest\n")
        # The IIAB checkout: calibre-web is an IIAB role; the image has an old copy of code_addons, no phyphox.
        write(os.path.join(self.iiab, "roles", "calibre-web", "tasks", "main.yml"), "- name: upstream\n")
        self.git("init", "-q")
        self.git("add", "roles")
        self.git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "iiab")
        write(os.path.join(self.iiab, "roles", "code_addons", "tasks", "main.yml"), "- name: addons v1\n")
        self.env = {**os.environ, "K2GO_CLONE_DIR": self.clone, "IIAB_DIR": self.iiab}

    def git(self, *args):
        subprocess.run(["git", "-C", self.iiab, *args], check=True)

    def fixup(self):
        return subprocess.run(["sh", FIXUP], env=self.env, stdin=subprocess.DEVNULL, capture_output=True,
                              text=True).stdout.strip()

    def role(self, name):
        return os.path.join(self.iiab, "roles", name)

    def read(self, *path):
        with open(os.path.join(*path)) as f:
            return f.read()

    def test_an_old_image_gets_every_k2go_role_from_the_clone(self):
        self.assertEqual("CHANGED", self.fixup())
        for name, home in (("phyphox", self.static), ("code_addons", self.src)):
            self.assertTrue(os.path.islink(self.role(name)), name)
            self.assertFalse(os.path.isabs(os.readlink(self.role(name))), "a relative link works in the box and the app")
            self.assertEqual(os.path.realpath(os.path.join(home, name)), os.path.realpath(self.role(name)))
        self.assertFalse(os.path.exists(self.role("conex-core")), "code that is not a role is not linked")
        self.assertEqual("- name: phyphox v2\n", self.read(self.role("phyphox"), "tasks", "main.yml"))
        self.assertEqual("- name: addons v2\n", self.read(self.role("code_addons"), "tasks", "main.yml"))
        self.assertEqual([], [n for n in os.listdir(os.path.join(self.iiab, "roles")) if n.startswith(".")])

    def test_a_role_of_iiab_does_not_change(self):
        self.fixup()
        self.assertFalse(os.path.islink(self.role("calibre-web")))
        self.assertEqual("- name: upstream\n", self.read(self.role("calibre-web"), "tasks", "main.yml"))

    def test_a_dash_node_update_changes_the_role_with_no_new_step(self):
        self.fixup()
        write(os.path.join(self.static, "phyphox", "tasks", "main.yml"), "- name: phyphox v3\n")
        self.assertEqual("APPLIED", self.fixup())
        self.assertEqual("- name: phyphox v3\n", self.read(self.role("phyphox"), "tasks", "main.yml"))

    def test_a_link_to_another_place_is_replaced(self):
        os.symlink(os.path.join(self.root, "gone"), self.role("phyphox"))
        self.assertEqual("CHANGED", self.fixup())
        self.assertEqual("- name: phyphox v2\n", self.read(self.role("phyphox"), "tasks", "main.yml"))

    def test_the_overlay_applier_keeps_the_links(self):
        self.fixup()
        # The real applier, next to the overlays of the small clone (it has no patches of IIAB to apply).
        applier = os.path.join(self.clone, "tools", "upstream-patches", "apply-upstream-patches.sh")
        shutil.copy(APPLIER, applier)
        out = subprocess.run(["bash", applier, "--root", self.iiab], capture_output=True, text=True)
        self.assertEqual(0, out.returncode, out.stderr)
        self.assertTrue(os.path.islink(self.role("phyphox")))
        self.assertEqual("APPLIED", self.fixup())

    def test_no_clone(self):
        shutil.rmtree(self.clone)
        self.assertTrue(self.fixup().startswith("NOT-APPLICABLE"))

    def test_the_iiab_tree_is_not_a_git_checkout(self):
        shutil.rmtree(os.path.join(self.iiab, ".git"))
        self.assertTrue(self.fixup().startswith("NOT-APPLICABLE"))
        self.assertFalse(os.path.exists(self.role("phyphox")))


if __name__ == "__main__":
    unittest.main()
