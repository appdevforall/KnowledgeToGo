import importlib.util
import os
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("make_page", os.path.join(HERE, "make-page.py"))
make_page = importlib.util.module_from_spec(spec)
spec.loader.exec_module(make_page)


class MakePage(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.out = os.path.join(self.dir, "index.html")
        self.wheels = os.path.join(self.dir, "wheels")
        os.mkdir(self.wheels)

    def wheel(self, name, data=b"x"):
        with open(os.path.join(self.wheels, name), "wb") as f:
            f.write(data)

    def page(self):
        with open(self.out, encoding="utf-8") as f:
            return make_page.read_page(f.read())

    def test_first_page_has_each_wheel(self):
        self.wheel("a-1-py3-none-any.whl")
        self.wheel("note.txt")
        make_page.main("-", self.wheels, self.out)
        self.assertEqual(["a-1-py3-none-any.whl"], list(self.page()))

    def test_published_lines_stay_and_a_name_keeps_its_hash(self):
        self.wheel("a-1-py3-none-any.whl", b"first")
        make_page.main("-", self.wheels, self.out)
        first = self.page()
        old = os.path.join(self.dir, "old.html")
        os.rename(self.out, old)
        self.wheel("a-1-py3-none-any.whl", b"built again")
        self.wheel("b-2-cp313-cp313-linux_armv7l.whl")
        make_page.main(old, self.wheels, self.out)
        now = self.page()
        self.assertEqual(2, len(now))
        self.assertEqual(first["a-1-py3-none-any.whl"], now["a-1-py3-none-any.whl"])

    def test_a_published_page_with_no_wheel_stops(self):
        old = os.path.join(self.dir, "old.html")
        with open(old, "w") as f:
            f.write("<html>error</html>")
        with self.assertRaises(SystemExit):
            make_page.main(old, self.wheels, self.out)


class BuildList(unittest.TestCase):
    def test_each_line_has_a_set_and_known_systems(self):
        with open(os.path.join(HERE, "build-list.txt")) as f:
            rows = [line.split() for line in f if line.strip() and not line.startswith("#")]
        names = [r[0] for r in rows]
        self.assertEqual(sorted(set(names)), sorted(names))
        self.assertEqual(sorted(names), sorted(f[:-4] for f in os.listdir(os.path.join(HERE, "sets"))))
        for row in rows:
            self.assertTrue(row[1:], row)
            self.assertLessEqual(set(row[1:]), {"arm64", "armv7l", "armv8l"}, row)
            if "armv8l" in row:
                self.assertIn("armv7l", row, "armv8l uses the armv7l wheels")


if __name__ == "__main__":
    unittest.main()
