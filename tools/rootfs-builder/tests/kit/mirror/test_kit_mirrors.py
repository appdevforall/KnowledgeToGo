#!/usr/bin/env python3
# K2GO-657: unit tests of the two kit mirrors (mirror_addons.py, mirror_code_assets.py) against a
# small published site on localhost. No internet.
import contextlib
import hashlib
import http.server
import io
import json
import os
import shutil
import sys
import tempfile
import threading
import unittest

ROLES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "..",
                     "upstream-patches", "overlays", "roles")
sys.path[:0] = [os.path.join(ROLES, "code_addons", "files"), os.path.join(ROLES, "code_assets", "files")]
import mirror_addons  # noqa: E402
import mirror_code_assets  # noqa: E402


def put(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data if isinstance(data, bytes) else data.encode())


class Site(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.server.seen.append(self.path.lstrip("/"))
        if self.server.busy > 0:
            self.server.busy -= 1
            self.send_error(503)
            return
        super().do_GET()


class MirrorTest(unittest.TestCase):
    hang = 0        # seconds that each try takes

    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.site, self.out = os.path.join(self.tmp, "site"), os.path.join(self.tmp, "out")
        self.server = http.server.ThreadingHTTPServer(
            ("127.0.0.1", 0), lambda *a: Site(*a, directory=self.site))
        self.server.seen, self.server.busy = [], 0
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.base = f"http://127.0.0.1:{self.server.server_port}"
        # No real waiting in the tests.
        for mod in (mirror_addons, mirror_code_assets):
            self.addCleanup(setattr, mod, "time", mod.time)
            mod.time = self
        self.slept, self.now = [], 0

    def monotonic(self):
        self.now += self.hang
        return self.now

    def sleep(self, seconds):
        self.slept.append(seconds)

    def run_main(self, mod, *args, out=None):
        stdout, stderr = io.StringIO(), io.StringIO()
        self.server.seen.clear()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            rc = mod.main(["--source-base", self.base, "--out", out or self.out, *args])
        return rc, stdout.getvalue(), stderr.getvalue()


class AddonsTest(MirrorTest):
    def setUp(self):
        super().setUp()
        self.page("v2/catalog.json")
        put(f"{self.site}/assets/styles.1.css", "body{}")
        self.one, self.two = self.addon("one", "cgp", True), self.addon("two", "cgt", False)
        self.publish("v1/catalog.json", [self.one])
        self.publish("v2/catalog.json", [self.one, self.two])

    def page(self, catalog, script=None):
        put(f"{self.site}/index.html", '<link rel="stylesheet" href="assets/styles.1.css">'
            '<script type="module" src="assets/app.1.js"></script>')
        put(f"{self.site}/assets/app.1.js", script or f'// not v1/catalog.json\nfetch("{catalog}").then()')

    def addon(self, slug, ext, tarball):
        out = {"slug": slug}
        for key, rel in (("iconUrl", f"p/{slug}.png"), ("iconDarkUrl", f"p/{slug}-night.png"), ("pageUrl", f"p/{slug}.html")):
            put(f"{self.site}/{rel}", f"{slug} {key}")
            out[key] = f"{self.base}/{rel}"
        for key, rel in [("download", f"dl/{slug}.{ext}")] + ([("sourceTarball", f"src/{slug}.tar.gz")] if tarball else []):
            data = f"{slug} {key}".encode()
            put(f"{self.site}/{rel}", data)
            out[key] = {"url": f"{self.base}/{rel}", "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
        return out

    def publish(self, rel, addons):
        put(f"{self.site}/{rel}", json.dumps({"generated": "now", "addons": addons}))

    def mirror(self, *args, **kw):
        return self.run_main(mirror_addons, *args, **kw)

    def served(self, rel):
        return os.path.isfile(os.path.join(self.out, rel))

    def test_mirrors_the_catalog_that_the_page_loads(self):
        rc, out, err = self.mirror()
        self.assertEqual(rc, 0, err)
        self.assertTrue(self.served("v2/catalog.json") and self.served("dl/two.cgt") and self.served("src/one.tar.gz"))
        self.assertFalse(self.served("v1/catalog.json"))
        with open(f"{self.out}/v2/catalog.json", encoding="utf-8") as f:
            self.assertEqual(json.load(f)["addons"][1]["download"]["url"], "/code-addons/dl/two.cgt")

    def test_follows_the_page_to_a_new_version(self):
        self.page("./v3/catalog.json")
        self.publish("v3/catalog.json", [self.two])
        rc, _, err = self.mirror()
        self.assertEqual((rc, self.served("v3/catalog.json")), (0, True), err)

    def assert_fails(self, word, *args):
        rc, _, err = self.mirror(*args)
        self.assertEqual(rc, 1, err)
        self.assertIn(word, err)

    def test_page_without_a_catalog(self):
        self.page(None, script="fetch(CATALOG_URL)")
        self.assert_fails("no JSON file")

    def test_empty_catalog(self):
        self.publish("v2/catalog.json", [])
        self.assert_fails("lists no add-ons")

    def test_addon_without_an_icon(self):
        del self.two["iconUrl"]
        self.publish("v2/catalog.json", [self.one, self.two])
        self.assert_fails("'two': iconUrl is missing")

    def test_missing_file(self):
        os.remove(f"{self.site}/dl/two.cgt")
        self.assert_fails("HTTP 404")
        self.assertEqual(self.slept, [])

    def test_changed_file(self):
        put(f"{self.site}/dl/one.cgp", "one downloaX")
        self.assert_fails("SHA MISMATCH dl/one.cgp")

    def test_waits_for_a_source_that_is_busy(self):
        self.server.busy = 3
        rc, _, err = self.mirror("--retry-wait", "240")
        self.assertEqual((rc, self.slept), (0, [3, 10, 20]), err)

    def test_stops_when_the_source_stays_down(self):
        self.server.busy = 10 ** 6
        self.assert_fails("no answer after", "--retry-wait", "240")
        self.assertEqual(sum(self.slept), 240)
        self.assertEqual(set(self.server.seen), {"index.html"})

    def test_a_source_that_hangs_uses_the_waiting_time(self):
        self.server.busy, self.hang = 10 ** 6, 60
        self.assert_fails("no answer after 4 tries", "--retry-wait", "240")
        self.assertEqual(self.slept, [3, 10, 20])

    def test_one_hang_does_not_end_a_run_with_a_short_wait(self):
        self.server.busy, self.hang = 2, 60
        rc, _, err = self.mirror("--retry-wait", "15")
        self.assertEqual(rc, 0, err)

    def test_catalog_outside_the_site(self):
        for name in ("/v2/catalog.json", "../v2/catalog.json", "https://other.example/v2/catalog.json"):
            self.page(name)
            self.assert_fails("outside the site")

    def test_file_path_outside_the_site(self):
        self.two["iconUrl"] = f"{self.base}/../../icon.png"
        self.publish("v2/catalog.json", [self.one, self.two])
        self.assert_fails("'two': iconUrl is missing or not under")

    # --- update of a box ---
    def test_box_with_the_old_catalog_gets_only_what_is_new(self):
        old = os.path.join(self.tmp, "old")
        self.page("v1/catalog.json")
        self.assertEqual(self.mirror(out=old)[0], 0)
        self.page("v2/catalog.json")
        os.remove(f"{self.out}/assets/app.1.js") if self.served("assets/app.1.js") else None
        os.rename(f"{self.site}/assets/app.1.js", f"{self.site}/assets/app.2.js")
        with open(f"{self.site}/index.html", encoding="utf-8") as f:
            put(f"{self.site}/index.html", f.read().replace("app.1.js", "app.2.js"))
        rc, _, err = self.mirror("--reuse-from", old)
        self.assertEqual(rc, 0, err)
        self.assertIn("dl/two.cgt", self.server.seen)
        for rel in ("dl/one.cgp", "src/one.tar.gz", "p/one.png"):
            self.assertNotIn(rel, self.server.seen)
            self.assertTrue(self.served(rel))

    def test_same_build_is_up_to_date(self):
        self.mirror()
        new = os.path.join(self.tmp, "new")
        rc, out, _ = self.mirror("--reuse-from", self.out, out=new)
        self.assertEqual((rc, "result: up-to-date" in out, os.path.exists(new)), (0, True, False))

    def test_plan_then_finalize(self):
        rc, out, err = self.mirror("--print-aria2-input")
        self.assertEqual(rc, 0, err)
        size = sum(a[k]["size"] for a in (self.one, self.two) for k in ("download", "sourceTarball") if k in a)
        self.assertEqual(out.splitlines()[0], f"#status=stage bytes={size}")
        self.assertEqual(out.count("checksum=sha-256="), 3)
        rc, _, err = self.mirror("--finalize-only")
        self.assertEqual((rc, err.count("MISSING")), (1, 3), err)
        for rel in ("dl/one.cgp", "dl/two.cgt", "src/one.tar.gz"):
            os.makedirs(os.path.dirname(f"{self.out}/{rel}"), exist_ok=True)
            shutil.copy(f"{self.site}/{rel}", f"{self.out}/{rel}")
        self.assertEqual(self.mirror("--finalize-only")[0], 0)

    def test_finalize_refuses_a_page_with_no_catalog_in_the_tree(self):
        self.mirror()
        os.rename(f"{self.out}/v2", f"{self.out}/v1")
        rc, _, err = self.mirror("--finalize-only")
        self.assertEqual((rc, "catalog.json" in err), (1, True), err)


class AssetsTest(MirrorTest):
    def setUp(self):
        super().setUp()
        self.manifest = os.path.join(self.tmp, "manifest.json")
        self.write_manifest([{"path": "release/a.br"}, {"path": "release/b.br"}])
        for name in ("a", "b"):
            put(f"{self.site}/release/{name}.br", name)
            put(f"{self.site}/release/{name}.br.md5", hashlib.md5(name.encode()).hexdigest())

    def write_manifest(self, assets):
        put(self.manifest, json.dumps({"assets": assets}))

    def mirror(self, *args, **kw):
        return self.run_main(mirror_code_assets, "--manifest", self.manifest, *args, **kw)

    def test_mirrors_every_file(self):
        rc, out, err = self.mirror()
        self.assertEqual((rc, "2 downloaded, 0 reused, 0 failed" in out), (0, True), err)

    def test_empty_manifest(self):
        self.write_manifest([])
        rc, _, err = self.mirror()
        self.assertEqual((rc, "lists no assets" in err), (1, True), err)

    def test_missing_file(self):
        os.remove(f"{self.site}/release/b.br")
        rc, _, err = self.mirror()
        self.assertEqual((rc, "FAIL release/b.br" in err), (1, True), err)

    def test_no_checksum_is_an_error_in_both_paths(self):
        os.remove(f"{self.site}/release/b.br.md5")
        for args in ((), ("--print-aria2-input",)):
            rc, out, err = self.mirror(*args)
            self.assertEqual((rc, "NO MD5 release/b.br" in err), (1, True), err)
        self.assertEqual(out, "")

    def test_waits_then_stops(self):
        self.server.busy = 10 ** 6
        rc, _, err = self.mirror("--retry-wait", "240")
        self.assertEqual((rc, sum(self.slept), "no answer after" in err), (1, 240, True), err)

    def test_update_reuses_what_did_not_change(self):
        self.mirror()
        put(f"{self.site}/release/b.br", "new b")
        put(f"{self.site}/release/b.br.md5", hashlib.md5(b"new b").hexdigest())
        rc, out, _ = self.mirror("--print-aria2-input", "--reuse-from", self.out, out=os.path.join(self.tmp, "new"))
        self.assertEqual((rc, out.count("checksum=md5="), "release/a.br" in out), (0, 1, False), out)


if __name__ == "__main__":
    unittest.main()
