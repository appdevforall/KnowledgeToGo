#!/usr/bin/env python3
# K2GO-657: unit tests of kit_content_check.py, the bake check of the developer kit content. Each
# test builds a small kit, serves it on localhost, breaks one thing, and reads the result. The
# first broken case is the defect of 2026-12: the page loads v2/catalog.json, the box has only v1.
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
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
import kit_content_check  # noqa: E402

CODE_PAGE = ('<html><script defer src="static/js/main.js"></script><select><option value="en">English'
             '</option><option value="es">Espanol</option></select><div id="content"></div></html>')
CODE_TEXT = '# Text\n<a href="static/apk/CodeOnTheGo-latest.apk">Download</a>\n<!-- <a href="static/apk/x.apk"> -->\n'
ADDONS_PAGE = ('<html><link rel="stylesheet" href="https://fonts.example/css"><link rel="stylesheet" '
               'href="assets/styles.css"><script type="module" src="assets/app.js"></script></html>')
PNG = b"\x89PNG fake"


class Quiet(http.server.SimpleHTTPRequestHandler):
    # The types that the nginx config of the phyphox role gives.
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map,
                      ".apk": "application/vnd.android.package-archive", ".md": "text/markdown",
                      ".asc": "application/pgp-signature"}

    def log_message(self, *args):
        pass


def put(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data if isinstance(data, bytes) else data.encode())


class KitTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.root, True)
        self.www = os.path.join(self.root, "library/www")
        self.vars("code_enabled: True\ncode_addons_enabled: True\ncode_assets_enabled: True\n")
        self.make_kit()
        server = http.server.ThreadingHTTPServer(
            ("127.0.0.1", 0), lambda *a: Quiet(*a, directory=self.www))
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.base = f"http://127.0.0.1:{server.server_port}"

    def vars(self, text):
        put(os.path.join(self.root, "etc/iiab/local_vars.yml"), text)

    def path(self, rel):
        return os.path.join(self.www, rel)

    def make_kit(self):
        put(self.path("code/index.html"), CODE_PAGE)
        put(self.path("code/static/js/main.js"), "let path = `static/content/${lang}.md`;")
        for lang in ("en", "es"):
            put(self.path(f"code/static/content/{lang}.md"), CODE_TEXT)
        apk = io.BytesIO()
        with zipfile.ZipFile(apk, "w") as z:
            z.writestr("AndroidManifest.xml", "x" * 500)
        put(self.path("code/static/apk/CodeOnTheGo-latest.apk"), apk.getvalue())

        put(self.path("code-addons/index.html"), ADDONS_PAGE)
        put(self.path("code-addons/assets/styles.css"), "body{}")
        put(self.path("code-addons/assets/app.js"), '// v1 stays for the app\nfetch("v2/catalog.json").then()')
        self.catalog = {"addons": [self.addon("one", "cgp", True), self.addon("two", "cgt", False)]}
        self.write_catalog()

        put(self.path("code-assets/release/a.zip.br"), b"asset")
        put(self.path("code-assets/release/a.zip.br.md5"), hashlib.md5(b"asset").hexdigest() + "  a.zip.br\n")
        put(self.path("code-assets/index.html"), '<html><a class="dl" href="release/a.zip.br" download>Get</a></html>')

    def addon(self, slug, ext, tarball):
        base = "/code-addons"
        put(self.path(f"code-addons/p/{slug}.png"), PNG)
        put(self.path(f"code-addons/p/{slug}-night.png"), PNG)
        put(self.path(f"code-addons/p/{slug}.html"), "<html></html>")
        out = {"slug": slug, "name": slug, "type": "plugin", "summary": "s", "version": "1", "tags": [],
               "iconUrl": f"{base}/p/{slug}.png", "iconDarkUrl": f"{base}/p/{slug}-night.png",
               "pageUrl": f"{base}/p/{slug}.html"}
        files = [("download", f"dl/{slug}.{ext}")] + ([("sourceTarball", f"src/{slug}.tar.gz")] if tarball else [])
        for key, rel in files:
            data = f"{slug} {key}".encode()
            put(self.path(f"code-addons/{rel}"), data)
            out[key] = {"url": f"{base}/{rel}", "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
        return out

    def write_catalog(self, rel="v2/catalog.json"):
        put(self.path(f"code-addons/{rel}"), json.dumps(self.catalog))

    def check(self, *expect):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            rc = kit_content_check.main(["--root", self.root, "--base-url", self.base, "--expect", *expect])
        return rc, out.getvalue()

    def assert_only_fails(self, part, *words):
        rc, out = self.check()
        self.assertEqual(rc, 1, out)
        fails = [line for line in out.splitlines() if not line.startswith("OK ")]
        self.assertEqual(len(fails), 1, out)
        self.assertTrue(fails[0].startswith(f"FAIL {part}: "), out)
        for word in words:
            self.assertIn(word, fails[0])

    def test_whole_kit_passes(self):
        rc, out = self.check()
        self.assertEqual(rc, 0, out)
        self.assertIn("OK add-ons: 2 add-ons from /code-addons/v2/catalog.json, 9 files", out)
        self.assertEqual(out.count("OK "), 3, out)

    # --- add-ons ---
    def test_page_loads_a_catalog_that_was_not_mirrored(self):
        os.rename(self.path("code-addons/v2"), self.path("code-addons/v1"))
        self.assert_only_fails("add-ons", "the page cannot load its catalog", "v2/catalog.json", "404")

    def test_empty_catalog(self):
        self.catalog = {"addons": []}
        self.write_catalog()
        self.assert_only_fails("add-ons", "lists no add-ons")

    def test_catalog_with_another_format(self):
        self.catalog = {"items": self.catalog["addons"]}
        self.write_catalog()
        self.assert_only_fails("add-ons", "not a catalog")

    def test_page_loads_its_data_in_another_way(self):
        put(self.path("code-addons/assets/app.js"), "fetch(CATALOG_URL)")
        self.assert_only_fails("add-ons", "no JSON file")

    def test_item_without_a_field_that_the_page_shows(self):
        del self.catalog["addons"][1]["tags"]
        self.write_catalog()
        self.assert_only_fails("add-ons", "two has no tags")

    def test_missing_download(self):
        os.remove(self.path("code-addons/dl/two.cgt"))
        self.assert_only_fails("add-ons", "dl/two.cgt", "404")

    def test_changed_download(self):
        put(self.path("code-addons/dl/one.cgp"), b"one downloaX")
        self.assert_only_fails("add-ons", "dl/one.cgp", "sha256")

    def test_empty_icon(self):
        put(self.path("code-addons/p/one.png"), b"")
        self.assert_only_fails("add-ons", "p/one.png is empty")

    def test_file_outside_the_box(self):
        self.catalog["addons"][0]["download"]["url"] = "https://addons.example.org/dl/one.cgp"
        self.write_catalog()
        self.assert_only_fails("add-ons", "one: download is not in the box")

    def test_missing_shell_asset(self):
        os.remove(self.path("code-addons/assets/styles.css"))
        self.assert_only_fails("add-ons", "assets/styles.css", "404")

    # --- Code on the Go ---
    def test_apk_is_a_web_page(self):
        put(self.path("code/static/apk/CodeOnTheGo-latest.apk"), "<html>Not found</html>")
        self.assert_only_fails("Code on the Go", "not a complete APK")

    def test_apk_is_cut_off(self):
        path = self.path("code/static/apk/CodeOnTheGo-latest.apk")
        with open(path, "rb") as f:
            data = f.read()
        put(path, data[:-30])
        self.assert_only_fails("Code on the Go", "not a complete APK")

    def test_text_is_missing(self):
        os.remove(self.path("code/static/content/es.md"))
        self.assert_only_fails("Code on the Go", "static/content/es.md", "404")

    def test_text_links_no_apk(self):
        put(self.path("code/static/content/en.md"), "# Text\n")
        self.assert_only_fails("Code on the Go", "links no APK")

    # --- build assets ---
    def test_asset_is_missing(self):
        os.remove(self.path("code-assets/release/a.zip.br"))
        self.assert_only_fails("build assets", "release/a.zip.br", "404")

    def test_asset_has_another_md5(self):
        put(self.path("code-assets/release/a.zip.br"), b"other")
        self.assert_only_fails("build assets", "md5")

    def test_page_lists_nothing(self):
        put(self.path("code-assets/index.html"), "<html></html>")
        self.assert_only_fails("build assets", "lists no downloads")

    # --- which parts the image has ---
    def test_only_the_parts_of_the_tier(self):
        self.vars("code_enabled: False\ncode_enabled: True\ncode_addons_enabled: False\n")
        shutil.rmtree(self.path("code-addons"))
        shutil.rmtree(self.path("code-assets"))
        rc, out = self.check()
        self.assertEqual((rc, out.count("OK "), out.count("Code on the Go")), (0, 1, 1), out)

    def test_value_written_in_another_way_counts_as_enabled(self):
        self.vars("code_enabled: 'True'\ncode_addons_enabled: yes\ncode_assets_enabled: \"False\"  # off\n")
        rc, out = self.check()
        self.assertEqual((rc, out.count("OK "), "build assets" in out), (0, 2, False), out)

    def test_expected_part_that_the_installer_did_not_enable(self):
        self.vars("code_enabled: True\n")
        shutil.rmtree(self.path("code-addons"))
        self.assertEqual(self.check()[0], 0)
        rc, out = self.check("code", "code_addons")
        self.assertEqual((rc, "FAIL add-ons: /code-addons/ answers HTTP 404" in out), (1, True), out)

    def test_enabled_part_that_was_not_installed(self):
        shutil.rmtree(self.path("code-assets"))
        self.assert_only_fails("build assets", "/code-assets/", "404")

    def test_served_part_that_the_variables_do_not_enable(self):
        self.vars("code_enabled: True\n")
        put(os.path.join(self.root, "etc/nginx/conf.d/code-addons-nginx.conf"), "location {}")
        self.write_catalog("v1/catalog.json")
        os.remove(self.path("code-addons/v2/catalog.json"))
        self.assert_only_fails("add-ons", "v2/catalog.json")

    def test_image_without_the_kit(self):
        self.vars("matomo_enabled: True\n")
        rc, out = self.check()
        self.assertEqual((rc, "no part of the kit" in out), (0, True), out)

    def test_unreadable_variables(self):
        os.remove(os.path.join(self.root, "etc/iiab/local_vars.yml"))
        rc, out = self.check()
        self.assertEqual((rc, out.startswith("FAIL kit: ")), (1, True), out)


class PhyphoxTest(unittest.TestCase):
    """K2GO-668: the phyphox page and the downloads that its version.json names. It uses the server
    and the helpers of KitTest, but not its tests."""

    vars, path, check, assert_only_fails = KitTest.vars, KitTest.path, KitTest.check, KitTest.assert_only_fails

    def setUp(self):
        KitTest.setUp(self)
        self.vars("phyphox_enabled: True\n")
        # A pin with no package: the tests do not depend on the sha256 in the repo pin.
        self.pin_docs(sha256="")

    def make_kit(self):
        put(self.path("phyphox/index.html"),
            '<html><script defer src="static/js/main.js"></script><select><option value="en">English'
            '</option><option value="ar">Arabic</option></select><div id="content"></div></html>')
        put(self.path("phyphox/static/js/main.js"),
            'fetchText(`static/content/${target}.md`); fetchText("files/version.json");')
        put(self.path("phyphox/static/css/main.css"), "body {}")
        put(self.path("phyphox/docs/index.html"),
            '<html><link rel="stylesheet" href="../static/css/main.css"><p>Docs</p></html>')
        for lang in ("en", "ar"):
            put(self.path(f"phyphox/static/content/{lang}.md"), '<a href="{{apk}}" download>Get</a>\n')
        apk = io.BytesIO()
        with zipfile.ZipFile(apk, "w") as z:
            z.writestr("AndroidManifest.xml", "x" * 500)
        self.info = {"version": "1.3.0", "versionCode": 1030003}
        for kind, name, data in (("apk", "phyphox-1.3.0.apk", apk.getvalue()),
                                 ("source", "phyphox-1.3.0-src.tar.gz", b"source tarball")):
            put(self.path(f"phyphox/files/{name}"), data)
            put(self.path(f"phyphox/files/{name}.asc"), "signature")
            self.info[kind] = {"file": name, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
        self.write_info()

    def write_info(self):
        put(self.path("phyphox/files/version.json"), json.dumps(self.info))

    def test_whole_kit_passes(self):
        rc, out = self.check("phyphox")
        self.assertEqual(rc, 0, out)
        self.assertIn("OK phyphox: page and placeholder docs page, text in 2 languages, version 1.3.0", out)
        self.assertEqual(out.count("OK "), 1, out)

    def pin_docs(self, commit="a" * 40, sha256="b" * 64):
        """A docs pin for this test only (an empty sha256: no package)."""
        pin = self.path("docs-pin.json")
        put(pin, json.dumps({"docs": {"commit": commit, "file": "p.tar.gz", "sha256": sha256}}))
        old = kit_content_check.PHYPHOX_DOCS_PIN
        kit_content_check.PHYPHOX_DOCS_PIN = pin
        self.addCleanup(setattr, kit_content_check, "PHYPHOX_DOCS_PIN", old)

    def test_pinned_docs_package_passes(self):
        self.pin_docs()
        put(self.path("phyphox/docs/BUILD.json"), json.dumps({"commit": "a" * 40}, indent=2))
        rc, out = self.check("phyphox")
        self.assertEqual(rc, 0, out)
        self.assertIn("OK phyphox: page and docs package aaaaaaaaaaaa,", out)

    def test_pinned_docs_package_is_missing(self):
        # The role kept the placeholder because the download failed.
        self.pin_docs()
        self.assert_only_fails("phyphox", "docs/ is not the pinned docs package", "404")

    def test_docs_package_of_another_commit(self):
        self.pin_docs()
        put(self.path("phyphox/docs/BUILD.json"), json.dumps({"commit": "c" * 40}))
        self.assert_only_fails("phyphox", "serves docs commit " + "c" * 40)

    def test_apk_is_missing(self):
        os.remove(self.path("phyphox/files/phyphox-1.3.0.apk"))
        self.assert_only_fails("phyphox", "files/phyphox-1.3.0.apk", "404")

    def test_apk_changed_after_the_update(self):
        put(self.path("phyphox/files/phyphox-1.3.0.apk"), b"PK\x03\x04 other")
        self.assert_only_fails("phyphox", "phyphox-1.3.0.apk", "sha256")

    def test_apk_without_the_apk_type(self):
        os.rename(self.path("phyphox/files/phyphox-1.3.0.apk"), self.path("phyphox/files/phyphox-1.3.0.bin"))
        self.info["apk"]["file"] = "phyphox-1.3.0.bin"
        os.rename(self.path("phyphox/files/phyphox-1.3.0.apk.asc"), self.path("phyphox/files/phyphox-1.3.0.bin.asc"))
        self.write_info()
        self.assert_only_fails("phyphox", "not application/vnd.android.package-archive")

    def test_signature_is_missing(self):
        os.remove(self.path("phyphox/files/phyphox-1.3.0-src.tar.gz.asc"))
        self.assert_only_fails("phyphox", "src.tar.gz.asc", "404")

    def test_no_version_file(self):
        os.remove(self.path("phyphox/files/version.json"))
        self.assert_only_fails("phyphox", "files/version.json", "404")

    def test_text_without_the_download_link(self):
        put(self.path("phyphox/static/content/ar.md"), "# Text\n")
        self.assert_only_fails("phyphox", "ar.md has no download link")

    def test_docs_style_is_missing(self):
        os.remove(self.path("phyphox/static/css/main.css"))
        self.assert_only_fails("phyphox", "main.css", "404")

    def test_docs_page_is_missing(self):
        shutil.rmtree(self.path("phyphox/docs"))
        self.assert_only_fails("phyphox", "/phyphox/docs/", "404")

    def test_expected_but_not_installed(self):
        shutil.rmtree(self.path("phyphox"))
        self.vars("code_enabled: False\n")
        rc, out = self.check("phyphox")
        self.assertEqual((rc, "FAIL phyphox: /phyphox/ answers HTTP 404" in out), (1, True), out)


if __name__ == "__main__":
    unittest.main()
