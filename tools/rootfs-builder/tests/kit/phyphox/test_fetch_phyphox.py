#!/usr/bin/env python3
# K2GO-668: unit tests of fetch_phyphox.py, the updater of the phyphox role, against a small F-Droid
# API and three mirrors on localhost. No internet. The signature check is replaced by a fake: gpgv
# itself is checked on the box (the role) and by hand against the real F-Droid files.
import contextlib
import io
import json
import os
import shutil
import sys
import tempfile
import threading
import unittest
import http.server

# K2GO-668: the whole phyphox role lives in static/phyphox.
ROLES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "..", "..", "static")
sys.path.insert(0, os.path.join(ROLES, "phyphox", "files"))
import fetch_phyphox  # noqa: E402

PKG = "de.rwth_aachen.phyphox"


def put(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data if isinstance(data, bytes) else data.encode())


class Site(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.server.seen.append(self.path)
        if self.path == "/api" and self.server.api_down > 0:
            self.server.api_down -= 1          # the API answers 502 this many times, then works
            self.send_error(502)
            return
        if self.path.startswith("/cut/") and self.path.endswith(".apk"):
            # A connection that drops after a part of the body: http.client raises IncompleteRead.
            self.send_response(200)
            self.send_header("Content-Length", "100000")
            self.end_headers()
            self.wfile.write(b"part of the APK")
            self.wfile.flush()
            self.close_connection = True
            return
        super().do_GET()

    def do_HEAD(self):
        if self.path.startswith("/slow/"):
            _slow_head(self)
            return
        super().do_HEAD()


def _slow_head(handler):
    """K2GO-682: a mirror that takes the HEAD and answers too late."""
    import time as _t
    _t.sleep(1)
    handler.send_response(200)
    handler.send_header("Content-Length", "1")
    handler.end_headers()


class FakeVerifier:
    """A file is "signed" when its signature file holds GOOD and the file does not start with BAD."""

    def __init__(self, key_path, workdir):
        pass

    def good(self, path, sig_path):
        with open(sig_path, "rb") as s, open(path, "rb") as f:
            return s.read() == b"GOOD" and not f.read(3) == b"BAD"


class Harness(unittest.TestCase):
    """A small F-Droid API and its mirrors on localhost, and a fake clock."""

    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.site, self.dest = os.path.join(self.tmp, "site"), os.path.join(self.tmp, "www", "files")
        self.server = http.server.ThreadingHTTPServer(
            ("127.0.0.1", 0), lambda *a: Site(*a, directory=self.site))
        self.server.seen = []
        self.server.api_down = 0
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.base = f"http://127.0.0.1:{self.server.server_port}"
        for name, value in (("Verifier", FakeVerifier), ("time", self)):
            self.addCleanup(setattr, fetch_phyphox, name, getattr(fetch_phyphox, name))
            setattr(fetch_phyphox, name, value)
        self.clock = 0
        self.publish(1030003, "1.3.0")

    # The fake clock of fetch_phyphox (time.monotonic, time.sleep, time.strftime, time.gmtime).
    def monotonic(self):
        return self.clock

    def sleep(self, s):
        self.clock += s

    def strftime(self, fmt, t):
        return "2026-12-24T00:00:00Z"

    def gmtime(self):
        return None

    def publish(self, code, name, mirrors=("m1", "m2", "m3"), bad=()):
        put(os.path.join(self.site, "api"), json.dumps(
            {"packageName": PKG, "suggestedVersionCode": code,
             "packages": [{"versionName": name, "versionCode": code}]}))
        for m in mirrors:
            for remote in (f"{PKG}_{code}.apk", f"{PKG}_{code}_src.tar.gz"):
                put(os.path.join(self.site, m, remote), (b"BAD " if m in bad else b"") + f"{m} {remote}".encode())
                put(os.path.join(self.site, m, remote + ".asc"), b"GOOD")

    def run_fetch(self, mirrors=("m0", "m1", "m2", "m3"), wait=60):
        out = io.StringIO()
        args = ["--api", f"{self.base}/api", "--key", "unused", "--dest", self.dest, "--retry-wait", str(wait)]
        for m in mirrors:
            args += ["--mirror", f"{self.base}/{m}"]
        with contextlib.redirect_stdout(out):
            rc = fetch_phyphox.main(args)
        return rc, out.getvalue()

    def info(self):
        with open(os.path.join(self.dest, "version.json"), encoding="utf-8") as f:
            return json.load(f)

class FetchTest(Harness):
    def test_first_fetch_skips_a_missing_mirror_and_a_bad_file(self):
        shutil.rmtree(os.path.join(self.site, "m1"))       # m0 never existed, m1 is gone
        self.publish(1030003, "1.3.0", mirrors=("m2", "m3"), bad=("m2",))
        rc, out = self.run_fetch()
        self.assertEqual(rc, 0, out)
        self.assertIn("result: updated 1.3.0", out)
        self.assertIn("m2: bad signature", out)
        info = self.info()
        self.assertEqual((info["version"], info["versionCode"]), ("1.3.0", 1030003))
        for kind, name in (("apk", "phyphox-1.3.0.apk"), ("source", "phyphox-1.3.0-src.tar.gz")):
            self.assertEqual(info[kind]["file"], name)
            with open(os.path.join(self.dest, name), "rb") as f:
                self.assertTrue(f.read().startswith(b"m3 "), f"{name} must come from m3")
            self.assertTrue(os.path.isfile(os.path.join(self.dest, name + ".asc")))
        self.assertFalse(os.path.exists(self.dest + ".new"))

    def test_config_file_gives_the_api_and_the_mirrors(self):
        conf = os.path.join(self.tmp, "fdroid.json")
        put(conf, json.dumps({"api": f"{self.base}/api", "mirrors": [f"{self.base}/m0", f"{self.base}/m3"]}))
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            rc = fetch_phyphox.main(["--config", conf, "--key", "unused", "--dest", self.dest])
        self.assertEqual(rc, 0, out.getvalue())
        with open(os.path.join(self.dest, "phyphox-1.3.0.apk"), "rb") as f:
            self.assertTrue(f.read().startswith(b"m3 "), "the APK must come from the config mirror m3")

    def test_role_config_file_is_valid(self):
        with open(os.path.join(ROLES, "phyphox", "files", "fdroid.json"), encoding="utf-8") as f:
            conf = json.load(f)
        self.assertTrue(conf["api"].startswith("https://f-droid.org/api/v1/packages/" + PKG))
        self.assertTrue(conf["mirrors"] and all(m.startswith("https://") for m in conf["mirrors"]))

    def test_no_sources_is_a_usage_error(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as stop:
            fetch_phyphox.main(["--key", "unused", "--dest", self.dest])
        self.assertEqual(stop.exception.code, 2)

    def test_progress_lines_end_with_the_size_of_each_file(self):
        rc, out = self.run_fetch()
        self.assertEqual(rc, 0, out)
        lines = [ln.split()[1:] for ln in out.splitlines() if ln.startswith("progress: ")]
        sizes = {1: len(f"m1 {PKG}_1030003.apk"), 2: len(f"m1 {PKG}_1030003_src.tar.gz")}
        for step, size in sizes.items():
            last = [ln for ln in lines if ln[:2] == [str(step), "2"]][-1]
            self.assertEqual(last[2:], [str(size), str(size)], out)

    def run_size(self, mirrors=("m0", "m1", "m2", "m3")):
        out = io.StringIO()
        args = ["--api", f"{self.base}/api", "--key", "unused", "--dest", self.dest, "--retry-wait", "0",
                "--size-only"]
        for m in mirrors:
            args += ["--mirror", f"{self.base}/{m}"]
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            rc = fetch_phyphox.main(args)
        return rc, out.getvalue()

    def test_size_only_gives_the_size_and_writes_nothing(self):
        # K2GO-682: the first mirror that has both files gives the size; m0 has none.
        rc, out = self.run_size()
        size = len(f"m1 {PKG}_1030003.apk") + len(f"m1 {PKG}_1030003_src.tar.gz")
        self.assertEqual((rc, out), (0, f"#status=stage bytes={size}\n"))
        self.assertFalse(os.path.exists(self.dest))
        self.assertFalse(os.path.exists(self.dest + ".new"))
        self.run_fetch()
        self.assertEqual(self.run_size(), (0, "#status=uptodate\n"))

    def test_size_only_with_no_mirror_size_is_not_known(self):
        self.assertEqual(self.run_size(mirrors=("m0",)), (0, "#status=stage bytes=0\n"))
        self.server.api_down = 1
        self.assertEqual(self.run_size()[0], 1)

    def test_size_plan_stops_at_a_silent_mirror(self):
        # K2GO-682: a silent first mirror ends the plan at once (the size is then not known).
        self.addCleanup(setattr, fetch_phyphox, "PLAN_TIMEOUT", fetch_phyphox.PLAN_TIMEOUT)
        fetch_phyphox.PLAN_TIMEOUT = 0.2
        os.makedirs(os.path.join(self.site, "slow"), exist_ok=True)
        self.assertEqual(self.run_size(mirrors=("slow", "m1")), (0, "#status=stage bytes=0\n"))

    def test_fetch_logs_the_plan_size_first(self):
        rc, out = self.run_fetch()
        size = len(f"m1 {PKG}_1030003.apk") + len(f"m1 {PKG}_1030003_src.tar.gz")
        self.assertIn(f"plan: bytes {size}", out)
        self.assertLess(out.index("plan: bytes"), out.index("progress: "))

    def test_same_version_downloads_nothing(self):
        self.run_fetch()
        self.server.seen.clear()
        rc, out = self.run_fetch()
        self.assertEqual((rc, "result: up-to-date 1.3.0" in out), (0, True), out)
        self.assertEqual(self.server.seen, ["/api"])

    def test_new_version_replaces_the_old_files(self):
        self.run_fetch()
        self.publish(1040001, "1.4.0")
        rc, out = self.run_fetch()
        self.assertEqual((rc, "result: updated 1.4.0" in out), (0, True), out)
        self.assertEqual(sorted(os.listdir(self.dest)), [
            "phyphox-1.4.0-src.tar.gz", "phyphox-1.4.0-src.tar.gz.asc", "phyphox-1.4.0.apk",
            "phyphox-1.4.0.apk.asc", "version.json"])

    def test_failure_keeps_the_served_files(self):
        self.run_fetch()
        before = self.info()
        self.publish(1040001, "1.4.0", bad=("m1", "m2", "m3"))
        rc, out = self.run_fetch(wait=30)
        self.assertEqual(rc, 3, out)
        self.assertIn("result: kept 1.3.0", out)
        self.assertIn("no mirror gave a file with a good F-Droid signature", out)
        self.assertEqual(self.info(), before)
        self.assertFalse(os.path.exists(self.dest + ".new"))
        self.assertGreater(self.clock, 0, "it must wait between the rounds of mirrors")

    def test_slow_mirrors_stop_at_the_budget(self):
        self.publish(1030003, "1.3.0", bad=("m1", "m2", "m3"))
        real_get = fetch_phyphox.http_get

        def slow_get(url, sink=None, progress=None):   # each mirror download takes 100 s of the fake clock
            if sink is not None:
                self.clock += 100
            return real_get(url, sink, progress)
        self.addCleanup(setattr, fetch_phyphox, "http_get", real_get)
        fetch_phyphox.http_get = slow_get
        rc, out = self.run_fetch(wait=150)
        self.assertEqual((rc, "in 150 s" in out), (1, True), out)
        self.assertLessEqual(self.clock, 150 + 2 * 100, "no new try may start after the budget")

    def test_api_down_keeps_the_served_files(self):
        self.run_fetch()
        before = self.info()
        os.remove(os.path.join(self.site, "api"))
        rc, out = self.run_fetch()
        self.assertEqual((rc, "could not ask F-Droid" in out, "result: kept 1.3.0" in out),
                         (3, True, True), out)
        self.assertEqual(self.info(), before)

    def test_api_down_for_a_short_time_is_asked_again(self):
        self.server.api_down = 2
        rc, out = self.run_fetch()
        self.assertEqual((rc, "result: updated 1.3.0" in out), (0, True), out)
        self.assertEqual(out.count("ask again in"), 2, out)
        self.assertGreater(self.clock, 0, "it must wait before it asks again")

    def test_api_error_that_does_not_heal_fails_at_once(self):
        os.remove(os.path.join(self.site, "api"))          # the API answers 404
        rc, out = self.run_fetch()
        self.assertEqual((rc, "ask again" in out), (1, False), out)
        self.assertEqual(self.clock, 0, "a 404 must not wait")

    def test_first_fetch_with_no_answer_fails(self):
        os.remove(os.path.join(self.site, "api"))
        rc, out = self.run_fetch()
        self.assertEqual((rc, "result: failed" in out), (1, True), out)
        self.assertFalse(os.path.exists(self.dest))

    def test_cut_connection_tries_the_next_mirror(self):
        self.publish(1030003, "1.3.0", mirrors=("cut", "m1"))
        rc, out = self.run_fetch(mirrors=("cut", "m1"))
        self.assertEqual((rc, "result: updated 1.3.0" in out), (0, True), out)
        self.assertIn("cut", out.split("got ")[0], "the cut mirror must be skipped first")
        with open(os.path.join(self.dest, "phyphox-1.3.0.apk"), "rb") as f:
            self.assertTrue(f.read().startswith(b"m1 "))

    def test_unexpected_version_name_is_refused(self):
        self.publish(1030003, "../../etc")
        rc, out = self.run_fetch()
        self.assertEqual((rc, "unexpected version name" in out), (1, True), out)
        self.assertFalse(os.path.exists(self.dest))

    def test_changed_file_on_disk_is_fetched_again(self):
        self.run_fetch()
        put(os.path.join(self.dest, "phyphox-1.3.0.apk"), b"cut")
        rc, out = self.run_fetch()
        self.assertEqual((rc, "result: updated 1.3.0" in out), (0, True), out)

    def test_dearmor_reads_the_pinned_key(self):
        key = os.path.join(ROLES, "phyphox", "files", "fdroid-signing-key.asc")
        with open(key, encoding="ascii") as f:
            data = fetch_phyphox.dearmor(f.read())
        self.assertEqual(data[0] & 0x80, 0x80, "an OpenPGP packet starts with the high bit set")
        self.assertGreater(len(data), 4000)


class DocsTest(Harness):
    """K2GO-682: the documentation package that docs.json pins, with the APK or alone (--docs-only)."""

    COMMIT = "9a1c0dbd3d121bc497d6dc09a13ea9a897b9febd"

    def setUp(self):
        super().setUp()
        self.docs = os.path.join(self.tmp, "www", "docs")
        put(os.path.join(self.docs, "index.html"), "placeholder")
        self.pin = os.path.join(self.tmp, "docs.json")
        self.package(self.COMMIT)

    def package(self, commit, members=None, sha=None):
        """Build the package on the site and pin it."""
        import hashlib
        import tarfile
        name = f"phyphox-docs-{commit[:12]}.tar.gz"
        path = os.path.join(self.site, "docs", name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        members = members if members is not None else {
            "site/index.html": "docs home", "site/api/index.html": "api",
            "BUILD.json": json.dumps({"commit": commit}), "LICENSES/GPL-3.0.txt": "gpl"}
        with tarfile.open(path, "w:gz") as tar:
            for mname, text in members.items():
                data = text.encode()
                info = tarfile.TarInfo(mname)
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
        with open(path, "rb") as f:
            got = hashlib.sha256(f.read()).hexdigest()
        put(self.pin, json.dumps({"docs": {"base": f"{self.base}/docs", "repo": "unused", "commit": commit,
                                           "file": name, "sha256": got if sha is None else sha}}))
        return os.path.getsize(path)

    def run_docs(self, *extra, only=True):
        args = ["--docs-pin", self.pin, "--docs-dest", self.docs, "--retry-wait", "30", *extra]
        if only:
            args.append("--docs-only")
        else:
            args += ["--api", f"{self.base}/api", "--key", "unused", "--dest", self.dest, "--mirror", f"{self.base}/m1"]
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            rc = fetch_phyphox.main(args)
        return rc, out.getvalue()

    def served(self, name="index.html"):
        with open(os.path.join(self.docs, name), encoding="utf-8") as f:
            return f.read()

    def test_docs_only_serves_the_package_then_is_up_to_date(self):
        rc, out = self.run_docs()
        self.assertEqual((rc, "result: updated documentation" in out), (0, True), out)
        self.assertEqual((self.served(), self.served("api/index.html")), ("docs home", "api"))
        self.assertTrue(os.path.isfile(os.path.join(self.docs, "LICENSES", "GPL-3.0.txt")))
        self.assertFalse(os.path.exists(os.path.join(self.docs, "site")))
        self.assertFalse(os.path.exists(self.docs + ".new"))
        self.assertNotIn("/api", self.server.seen, "--docs-only must not ask F-Droid")
        self.server.seen.clear()
        rc, out = self.run_docs()
        self.assertEqual((rc, "result: up-to-date documentation" in out), (0, True), out)
        self.assertEqual(self.server.seen, [], "a served pin downloads nothing")

    def test_wrong_sha256_keeps_the_served_page(self):
        self.package(self.COMMIT, sha="0" * 64)
        rc, out = self.run_docs()
        self.assertEqual((rc, "the pin says" in out), (3, True), out)
        self.assertEqual(self.served(), "placeholder")
        self.assertFalse(os.path.exists(self.docs + ".new"))

    def test_member_outside_the_folder_is_refused(self):
        self.package(self.COMMIT, members={"site/index.html": "x", "../evil.txt": "x",
                                           "BUILD.json": "{}", "LICENSES/a.txt": "a"})
        rc, out = self.run_docs()
        self.assertEqual(rc, 3, out)
        self.assertEqual(self.served(), "placeholder")
        self.assertFalse(os.path.exists(os.path.join(self.tmp, "www", "evil.txt")))

    def test_incomplete_package_is_refused(self):
        self.package(self.COMMIT, members={"site/index.html": "x", "BUILD.json": "{}"})   # no LICENSES
        rc, out = self.run_docs()
        self.assertEqual((rc, "not complete" in out), (3, True), out)
        self.assertEqual(self.served(), "placeholder")

    def test_no_package_yet_keeps_the_placeholder(self):
        self.package(self.COMMIT, sha="")
        rc, out = self.run_docs()
        self.assertEqual((rc, "result: up-to-date documentation" in out), (0, True), out)
        self.assertEqual(self.served(), "placeholder")

    def test_new_pin_replaces_the_served_package(self):
        self.run_docs()
        self.package("b" * 40, members={"site/index.html": "new home", "BUILD.json": json.dumps({"commit": "b" * 40}),
                                        "LICENSES/a.txt": "a"})
        rc, out = self.run_docs()
        self.assertEqual((rc, self.served()), (0, "new home"), out)
        self.assertFalse(os.path.exists(os.path.join(self.docs, "api")), "nothing of the old package stays")

    def test_apk_and_docs_in_one_run_count_both_in_the_plan(self):
        docs = os.path.getsize(os.path.join(self.site, "docs", f"phyphox-docs-{self.COMMIT[:12]}.tar.gz"))
        apk = len(f"m1 {PKG}_1030003.apk") + len(f"m1 {PKG}_1030003_src.tar.gz")
        rc, out = self.run_docs("--size-only", only=False)
        self.assertEqual((rc, out), (0, f"#status=stage bytes={apk + docs}\n"))
        rc, out = self.run_docs(only=False)
        self.assertEqual((rc, "result: updated 1.3.0" in out, f"plan: bytes {apk + docs}" in out), (0, True, True), out)
        steps = {ln.split()[1] + "/" + ln.split()[2] for ln in out.splitlines() if ln.startswith("progress: ")}
        self.assertEqual(steps, {"1/3", "2/3", "3/3"}, out)
        self.assertEqual(self.served(), "docs home")
        self.assertEqual(self.run_docs("--size-only", only=False), (0, "#status=uptodate\n"))

    def test_docs_only_size(self):
        size = os.path.getsize(os.path.join(self.site, "docs", f"phyphox-docs-{self.COMMIT[:12]}.tar.gz"))
        self.assertEqual(self.run_docs("--size-only"), (0, f"#status=stage bytes={size}\n"))

    def test_docs_pin_needs_the_dest(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as stop:
            fetch_phyphox.main(["--docs-only", "--docs-pin", self.pin])
        self.assertEqual(stop.exception.code, 2)

    def test_role_docs_pin_is_valid(self):
        pin = fetch_phyphox.read_docs_pin(os.path.join(ROLES, "phyphox", "files", "docs.json"))
        self.assertIsNotNone(pin, "the role pins a package")
        self.assertTrue(pin["base"].startswith("https://"))
        self.assertEqual(pin["file"], f"phyphox-docs-{pin['commit'][:12]}.tar.gz")


if __name__ == "__main__":
    unittest.main()
