#!/usr/bin/env python3
# kit_content_check.py: K2GO-657. Checks over HTTP that a started box serves the content of the
# developer kit: Code on the Go (/code/), the add-ons (/code-addons/), the build assets
# (/code-assets/) and phyphox (/phyphox/, K2GO-668). smoke-rootfs.sh runs it on each baked image;
# a finding fails the bake.
#
# It follows the path of the browser: the page, the files that the page loads, the catalog, and
# every file that the catalog names. It shares no code with the mirror scripts, so an error in a
# mirror does not hide itself here.
#
# A part is checked when the caller expects it (--expect: smoke-rootfs.sh names the parts of the
# tier), when etc/iiab/local_vars.yml enables its role, or when nginx has a config for it. So a part
# that the installer did not enable by mistake is also a finding.
#
# Usage: kit_content_check.py --root <rootfs> [--expect code code_addons code_assets phyphox]
#                             [--base-url http://127.0.0.1:8085]
# Prints one line for each finding: "OK <part>: ..." or "FAIL <part>: ...".
# Exit 0: no FAIL line. Exit 1: one or more FAIL lines. Exit 2: usage error.
# Copyright (c) 2026 AppDevForAll.
import argparse
import hashlib
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from html.parser import HTMLParser
from typing import NamedTuple

TIMEOUT = 60
CHUNK = 1 << 20
TAIL = 1 << 17              # more than the end record of a zip with the longest comment
LIST_MAX = 8                # at most this many findings of one kind are listed
# The pin of the phyphox documentation package (K2GO-668): with a sha256, the box must serve it.
PHYPHOX_DOCS_PIN = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                                "upstream-patches", "overlays", "roles", "phyphox", "files", "docs.json")

# The JSON file that a page script loads: fetch("v2/catalog.json").
PAGE_DATA = re.compile(r"""\bfetch\(\s*["'`]([^"'`$]+\.json)["'`]""")


class Broken(Exception):
    """One part of the kit does not serve its content. The message says what is missing."""


class File(NamedTuple):
    """What the box gave for one URL. `body` is None when the caller did not keep it."""
    body: bytes
    size: int
    md5: str
    sha256: str
    head: bytes
    tail: bytes
    ctype: str


class Page(HTMLParser):
    """The files that a page loads, its download links, and the values of its <option> tags."""

    def __init__(self, text):
        super().__init__()
        self.loads, self.links, self.options = [], [], []
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag in ("script", "img") and a.get("src"):
            self.loads.append(a["src"])
        elif tag == "link" and a.get("href") and (a.get("rel") or "") in ("stylesheet", "icon"):
            self.loads.append(a["href"])
        elif tag == "a" and a.get("href"):
            self.links.append(a["href"])
        elif tag == "option" and a.get("value"):
            self.options.append(a["value"])


class Box:
    """HTTP reads of the started box."""

    def __init__(self, base_url):
        self.base = base_url.rstrip("/")

    def url(self, ref, page="/"):
        """The URL that a browser on `page` opens for `ref`; None when it is outside the box."""
        full = urllib.parse.urljoin(self.base + page, ref)
        return full if full.startswith(self.base + "/") else None

    def read(self, url, keep=True):
        """The File at `url`. An answer that is not 200, is empty or is cut off: Broken."""
        md5, sha, size, head, tail, parts = hashlib.md5(), hashlib.sha256(), 0, b"", b"", []
        try:
            with urllib.request.urlopen(url, timeout=TIMEOUT) as r:
                ctype = r.headers.get_content_type()
                want = r.headers.get("Content-Length")
                while True:
                    data = r.read(CHUNK)
                    if not data:
                        break
                    head = head or data[:4]
                    size += len(data)
                    md5.update(data)
                    sha.update(data)
                    tail = (tail + data)[-TAIL:]
                    if keep:
                        parts.append(data)
        except urllib.error.HTTPError as e:
            raise Broken(f"{self.short(url)} answers HTTP {e.code}") from e
        except (OSError, http.client.HTTPException) as e:
            raise Broken(f"{self.short(url)} does not answer: {e}") from e
        if size == 0:
            raise Broken(f"{self.short(url)} is empty")
        if want is not None and size != int(want):
            raise Broken(f"{self.short(url)} gives {size} of {want} bytes")
        return File(b"".join(parts) if keep else None, size, md5.hexdigest(), sha.hexdigest(),
                    head, tail, ctype)

    def text(self, url):
        return self.read(url).body.decode("utf-8", "replace")

    def short(self, url):
        return url[len(self.base):]

    def open_page(self, path):
        """The page at `path`, with every local file that it loads. Returns (Page, script texts)."""
        html = self.read(self.base + path)
        if html.ctype != "text/html":
            raise Broken(f"{path} is {html.ctype}, not a page")
        page, scripts = Page(html.body.decode("utf-8", "replace")), []
        for ref in page.loads:
            url = self.url(ref, path)       # None: a font or an icon from the internet, not needed
            if url and not ref.startswith("data:"):
                text = self.text(url)
                if urllib.parse.urlsplit(url).path.endswith(".js"):
                    scripts.append(text)
        return page, scripts


def several(findings, what):
    """Raise one error for a list of findings, so the log names the first ones and the number."""
    if findings:
        more = f" (and {len(findings) - LIST_MAX} more)" if len(findings) > LIST_MAX else ""
        raise Broken(f"{len(findings)} {what}: " + "; ".join(findings[:LIST_MAX]) + more)


def is_whole_zip(f):
    """True when a file is a zip (an APK is one) with nothing cut off: its end record must point to
    a central directory that ends where the end record starts."""
    tail = f.tail
    at = tail.rfind(b"PK\x05\x06")
    if not f.head.startswith(b"PK\x03\x04") or at < 0 or len(tail) - at < 22:
        return False
    cd_size = int.from_bytes(tail[at + 12:at + 16], "little")
    cd_start = int.from_bytes(tail[at + 16:at + 20], "little")
    comment = int.from_bytes(tail[at + 20:at + 22], "little")
    end = f.size - len(tail) + at
    return cd_size > 0 and cd_start + cd_size == end and end + 22 + comment == f.size


def check_code(box):
    """Code on the Go: the page, its text in each language, and the APK that the text links."""
    path = "/code/"
    page, scripts = box.open_page(path)
    if not any("static/content/" in s for s in scripts):
        raise Broken("the page does not load its text from static/content/. The page changed: adapt "
                     "kit_content_check.py")
    if not page.options:
        raise Broken("the page offers no language")
    apks = set()
    for lang in page.options:
        ref = f"static/content/{lang}.md"
        text = box.text(box.url(ref, path))
        links = {u for u in Page(text).links if urllib.parse.urlsplit(u).path.endswith(".apk")}
        if not links:
            raise Broken(f"{path}{ref} links no APK")
        apks |= links
    sizes = []
    for ref in sorted(apks):
        url = box.url(ref, path)
        if not url:
            raise Broken(f"the APK is not in the box: {ref}")
        apk = box.read(url, keep=False)
        if not is_whole_zip(apk):
            raise Broken(f"{box.short(url)} ({apk.size} bytes) is not a complete APK")
        sizes.append(f"{url.rsplit('/', 1)[-1]} {apk.size / 1e6:.0f} MB")
    return f"page, text in {len(page.options)} languages, {', '.join(sizes)}"


def check_addons(box):
    """The add-ons: the catalog that the page loads has items, the items have what the page shows,
    and every file of every item is in the box with the size and sha256 of the catalog."""
    path = "/code-addons/"
    _, scripts = box.open_page(path)
    names = sorted({n for s in scripts for n in PAGE_DATA.findall(s)})
    if len(names) != 1:
        raise Broken(f"the page must load one catalog; its scripts load {', '.join(names) or 'no JSON file'}")
    url = box.url(names[0], path)
    if not url:
        raise Broken(f"the page loads its catalog from outside the box: {names[0]}")
    try:
        addons = json.loads(box.text(url))["addons"]
    except Broken as e:
        raise Broken(f"the page cannot load its catalog: {e}") from e
    except (ValueError, KeyError, TypeError) as e:
        raise Broken(f"{box.short(url)} is not a catalog with an 'addons' list: {e!r}") from e
    if not isinstance(addons, list) or not addons:
        raise Broken(f"{box.short(url)} lists no add-ons")

    bad, files = [], 0
    for addon in addons:
        slug = addon.get("slug") or addon.get("name") or "?"
        # What the page reads for each card; one item without it stops the whole list.
        lacks = [k for k in ("name", "type", "summary", "version") if not addon.get(k)]
        if not isinstance(addon.get("tags"), list):
            lacks.append("tags")
        if lacks:
            bad.append(f"{slug} has no {', '.join(lacks)}")
        wanted = [(k, addon.get(k), None, "image/") for k in ("iconUrl", "iconDarkUrl")]
        wanted.append(("pageUrl", addon.get("pageUrl"), None, "text/html"))
        for key in ("download", "sourceTarball"):
            entry = addon.get(key)
            if entry or key == "download":      # a template has no source tarball
                entry = entry or {}
                wanted.append((key, entry.get("url"), entry, ""))
        for key, ref, entry, want_type in wanted:
            target = box.url(ref, path) if ref else None
            if not target:
                bad.append(f"{slug}: {key} is not in the box: {ref}")
                continue
            try:
                got = box.read(target, keep=False)
            except Broken as e:
                bad.append(f"{slug}: {e}")
                continue
            files += 1
            if not got.ctype.startswith(want_type):
                bad.append(f"{slug}: {box.short(target)} is {got.ctype}, not {want_type}")
            if entry is not None and (got.size != entry.get("size") or got.sha256 != entry.get("sha256")):
                bad.append(f"{slug}: {box.short(target)} does not have the size and sha256 of the catalog")
    several(bad, f"problems in the {len(addons)} add-ons of {box.short(url)}")
    return f"{len(addons)} add-ons from {box.short(url)}, {files} files"


def check_assets(box):
    """The build assets: the page lists downloads, and each one has the md5 that is next to it."""
    path = "/code-assets/"
    page, _ = box.open_page(path)
    if not page.links:
        raise Broken("the page lists no downloads")
    bad, total = [], 0
    for ref in page.links:
        url = box.url(ref, path)
        if not url:
            bad.append(f"{ref} is not in the box")
            continue
        try:
            got = box.read(url, keep=False)
            if box.text(url + ".md5").split()[:1] != [got.md5]:
                bad.append(f"{box.short(url)} does not have the md5 of its .md5 file")
            total += got.size
        except Broken as e:
            bad.append(str(e))
    several(bad, f"problems in the {len(page.links)} files of the page")
    return f"{len(page.links)} files, {total / 1e6:.0f} MB"


APK_TYPE = "application/vnd.android.package-archive"


def check_phyphox(box):
    """phyphox (K2GO-668): the page, its text in each language, and the downloads that version.json
    names. version.json comes from the updater, so the files must have its size and sha256. The APK
    must come with the APK type, or the browser does not offer to install it."""
    path = "/phyphox/"
    page, scripts = box.open_page(path)
    if not any("static/content/" in s and "files/version.json" in s for s in scripts):
        raise Broken("the page does not load static/content/ and files/version.json. The page "
                     "changed: adapt kit_content_check.py")
    if not page.options:
        raise Broken("the page offers no language")
    bad = []
    for lang in page.options:
        ref = f"static/content/{lang}.md"
        try:
            if "{{apk}}" not in box.text(box.url(ref, path)):
                bad.append(f"{path}{ref} has no download link")
        except Broken as e:
            bad.append(str(e))
    several(bad, f"problems in the {len(page.options)} languages of the page")
    # The documentation page and the files that it loads. With a package in the pin, the box must
    # serve that package: the role keeps the placeholder when the download fails.
    box.open_page(path + "docs/")
    with open(PHYPHOX_DOCS_PIN, encoding="utf-8") as f:
        pin = json.load(f)["docs"]
    docs = "placeholder docs page"
    if pin.get("sha256"):
        url = box.url("docs/BUILD.json", path)
        try:
            served = json.loads(box.text(url)).get("commit")
        except (Broken, ValueError, AttributeError) as e:
            raise Broken(f"{path}docs/ is not the pinned docs package ({e})") from e
        if served != pin["commit"]:
            raise Broken(f"{path}docs/ serves docs commit {served}, the pin is {pin['commit']}")
        docs = "docs package " + pin["commit"][:12]
    url = box.url("files/version.json", path)
    try:
        info = json.loads(box.text(url))
        files = [(kind, info[kind]["file"], info[kind]["size"], info[kind]["sha256"])
                 for kind in ("apk", "source")]
    except (ValueError, KeyError, TypeError) as e:
        raise Broken(f"{box.short(url)} does not name the APK and the source tarball: {e!r}") from e
    for kind, name, size, sha in files:
        got = box.read(box.url(f"files/{name}", path), keep=False)
        if (got.size, got.sha256) != (size, sha):
            raise Broken(f"{path}files/{name} does not have the size and sha256 of version.json")
        if kind == "apk":
            if not is_whole_zip(got):
                raise Broken(f"{path}files/{name} ({got.size} bytes) is not a complete APK")
            if got.ctype != APK_TYPE:
                raise Broken(f"{path}files/{name} is {got.ctype}, not {APK_TYPE}")
        box.read(box.url(f"files/{name}.asc", path), keep=False)
    return (f"page and {docs}, text in {len(page.options)} languages, version {info.get('version')}, "
            f"APK {files[0][2] / 1e6:.0f} MB, source {files[1][2] / 1e6:.0f} MB")


# (role, name in the log, nginx config file, check)
PARTS = (
    ("code", "Code on the Go", "code-nginx.conf", check_code),
    ("code_addons", "add-ons", "code-addons-nginx.conf", check_addons),
    ("code_assets", "build assets", "code-assets-nginx.conf", check_assets),
    ("phyphox", "phyphox", "phyphox-nginx.conf", check_phyphox),
)


def parts_of(root, expected):
    """The parts that this image must serve: the expected ones, and every other one that it has."""
    with open(os.path.join(root, "etc/iiab/local_vars.yml"), encoding="utf-8") as f:
        text = f.read()
    out = []
    for part in PARTS:
        values = re.findall(rf"(?m)^\s*{part[0]}_enabled\s*:\s*([^\s#]+)", text)
        # YAML: the last value wins. A value that is not clearly "off" counts as on: check the part.
        on = bool(values) and values[-1].strip("\"'").lower() not in ("false", "no", "off")
        if part[0] in expected or on or os.path.exists(os.path.join(root, "etc/nginx/conf.d", part[2])):
            out.append(part)
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description="Check the developer kit content of a started box.")
    ap.add_argument("--root", required=True, help="the rootfs of the box (to read which parts it has)")
    ap.add_argument("--expect", nargs="*", default=[], choices=[part[0] for part in PARTS],
                    help="the parts that this image must have")
    ap.add_argument("--base-url", default="http://127.0.0.1:8085")
    args = ap.parse_args(argv)
    try:
        parts = parts_of(args.root, args.expect)
    except OSError as e:
        print(f"FAIL kit: cannot read which parts this image has: {e}")
        return 1
    if not parts:
        print("OK kit: this image has no part of the kit")
    rc = 0
    for _, name, _, check in parts:
        try:
            print(f"OK {name}: {check(Box(args.base_url))}", flush=True)
        except Broken as e:
            print(f"FAIL {name}: {e}", flush=True)
            rc = 1
    return rc


if __name__ == "__main__":
    sys.exit(main())
