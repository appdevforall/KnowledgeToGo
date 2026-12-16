#!/usr/bin/env python3
# Contract test (K2GO-657): what the publishers of the developer kit serve today is what this repo
# can mirror and show. It reads the live sites, but only the small files (about 5 MB).
#
#   add-ons       the real mirror script runs against the live site, then Chrome opens the mirrored
#                 page and the number of cards must be the number of add-ons in the catalog.
#   build assets  our manifest lists the assets that Code on the Go itself loads, and the source has
#                 each file with a checksum.
#   Code on the Go  the address of the upstream role gives an APK, and the role still has the page
#                 format that kit_content_check.py reads in the bake.
#
# Set CODE_DEFAULTS_YML to roles/code/defaults/main.yml of upstream iiab (the pre-build workflow
# does). SKIPs when the variable is unset. CHROME names the browser (default: google-chrome).
import contextlib
import functools
import http.server
import io
import os
import re
import subprocess
import sys
import tempfile
import threading
import unittest
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROLES = os.path.join(HERE, "..", "..", "..", "..", "upstream-patches", "overlays", "roles")
sys.path[:0] = [os.path.join(ROLES, "code_addons", "files"), os.path.join(ROLES, "code_assets", "files")]
import mirror_addons  # noqa: E402
import mirror_code_assets  # noqa: E402

CODE_DEFAULTS = os.environ.get("CODE_DEFAULTS_YML", "")
CHROME = os.environ.get("CHROME", "google-chrome")
RETRY_WAIT = 120
WAIT = mirror_addons.Retry(RETRY_WAIT)      # one wait for all requests: an outage ends the run soon
COGO = "https://raw.githubusercontent.com/appdevforall/CodeOnTheGo/main/"
COGO_BUILD = COGO + "app/build.gradle.kts"
COGO_CONSTANTS = (COGO + "composite-builds/build-deps-common/constants/src/main/java/org/adfa/"
                  "constants/constants.kt")


def role_var(path, name):
    """The plain value of one variable of a role defaults file."""
    with open(path, encoding="utf-8") as f:
        m = re.search(rf'(?m)^{name}:\s*"?([^"\n]+?)"?\s*$', f.read())
    if not m:
        raise AssertionError(f"{path} has no {name}")
    return m.group(1)


def get(url, method="GET"):
    return mirror_addons.fetch(url, WAIT, method=method)


class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


@unittest.skipUnless(CODE_DEFAULTS, "set CODE_DEFAULTS_YML to the upstream roles/code/defaults/main.yml")
class KitUpstream(unittest.TestCase):
    def test_addons_mirror_shows_every_addon(self):
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as www:
            out = os.path.join(www, "code-addons")
            source = role_var(os.path.join(ROLES, "code_addons", "defaults", "main.yml"), "code_addons_source_base")
            log = io.StringIO()
            # --limit-large 1: ask only for the size of the add-on archives.
            with contextlib.redirect_stdout(log), contextlib.redirect_stderr(log):
                rc = mirror_addons.main(["--source-base", source, "--serve-base", "/code-addons", "--out", out,
                                         "--limit-large", "1", "--retry-wait", str(RETRY_WAIT)])
            self.assertEqual(rc, 0, log.getvalue())
            with open(os.path.join(out, "index.html"), "rb") as f:
                rel = mirror_addons.page_catalog(f.read(), lambda r: read(out, r))
            addons = len(mirror_addons.parse_catalog(read(out, rel), rel))
            self.assertEqual(self.cards(www), addons, f"the page does not show the add-ons of {rel}")

    def cards(self, www):
        """The number of add-on cards that Chrome shows on the mirrored page."""
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Quiet, directory=www))
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as profile:
            dom = subprocess.run(
                [CHROME, "--headless", "--disable-gpu", "--no-first-run", f"--user-data-dir={profile}",
                 "--virtual-time-budget=20000", "--dump-dom",
                 f"http://127.0.0.1:{server.server_port}/code-addons/"],
                capture_output=True, timeout=180, check=True).stdout.decode("utf-8", "replace")
        dom = re.sub(r"<template\b.*?</template>", "", dom, flags=re.S)    # the empty model of a card
        return len(re.findall(r'<li[^>]*\bclass="card[" ]', dom))

    def test_build_assets_are_those_of_code_on_the_go(self):
        build = get(COGO_BUILD)[0].decode()
        block = re.search(r"val releaseAssets\s*=\s*listOf\((.*?)\n\t?\)", build, re.S)
        self.assertTrue(block, "app/build.gradle.kts has no releaseAssets list")
        names = dict(re.findall(r'const val (\w+) = "([^"]*)"', get(COGO_CONSTANTS)[0].decode()))

        def expand(text):
            for _ in range(5):
                text = re.sub(r"\$\{?(\w+)\}?", lambda m: names.get(m.group(1), m.group(0)), text)
            return text
        theirs = {expand(p) for p in re.findall(r'"\$devAssetsBaseUrl/([^"]+)"', block.group(1))}
        ours = {a["path"] for a in mirror_code_assets.load_manifest(mirror_code_assets.MANIFEST_DEFAULT)}
        self.assertEqual(ours, theirs, "code_assets_manifest.json is not the releaseAssets list of Code on the Go")

    def test_build_assets_source_has_every_file(self):
        source = role_var(os.path.join(ROLES, "code_assets", "defaults", "main.yml"), "code_assets_source_base")
        for asset in mirror_code_assets.load_manifest(mirror_code_assets.MANIFEST_DEFAULT):
            url = f"{source}/{asset['path']}"
            self.assertGreater(get(url, "HEAD")[1] or 0, 0, url)
            self.assertTrue(mirror_code_assets.parse_md5(get(url + ".md5")[0].decode()), url + ".md5")

    def test_code_on_the_go_address_gives_an_apk(self):
        name = role_var(CODE_DEFAULTS, "code_apk_64bit_filename")
        name = name.replace("{{ code_apk_64bit_pattern }}", role_var(CODE_DEFAULTS, "code_apk_64bit_pattern"))
        url = f"{role_var(CODE_DEFAULTS, 'code_download_url')}/{name}"
        get(url, "HEAD")        # waits for a source that is busy
        req = urllib.request.Request(
            url, headers={"User-Agent": mirror_addons.USER_AGENT, "Range": "bytes=0-3"})
        with urllib.request.urlopen(req, timeout=60) as r:
            self.assertEqual(r.read(4), b"PK\x03\x04", f"{url} is not an APK")

    def test_code_on_the_go_page_has_the_format_of_the_bake_check(self):
        role = os.path.dirname(os.path.dirname(CODE_DEFAULTS))
        self.assertIn(b"static/content/", read(role, "files/static/js/main.js"))
        langs = re.findall(r'<option value="(\w+)"', read(role, "templates/index.html.j2").decode())
        self.assertTrue(langs, "templates/index.html.j2 offers no language")
        for lang in langs:
            self.assertRegex(read(role, f"templates/content/{lang}.md.j2").decode(),
                             r'<a href="static/apk/\{\{ code_apk_64bit_filename \}\}"')


def read(out, rel):
    with open(os.path.join(out, rel), "rb") as f:
        return f.read()


if __name__ == "__main__":
    unittest.main()
