#!/usr/bin/env python3
"""Mirror the Code on the Go add-ons gallery for offline serving.

Download the published static site (shell, catalog, and per-add-on files) from a
source base (default: the public R2 site) into a local directory, then rewrite the
catalog base to the local serve path. The download set is discovered by following
references from one anchor, so it never carries a hardcoded file list:

  - index.html names its own shell assets in its link, script, and img tags.
  - The page script names the catalog that the page reads (K2GO-657). The site
    publishes more than one version; a fixed version here gave an empty gallery
    when the page moved from v1 to v2.
  - That catalog lists every per-add-on file; the download and the source tarball
    each carry a sha256. A template has no source tarball.

After a mirror, check_tree() follows the same path in the mirrored tree and fails
when the page names no catalog, the catalog is empty, or a file is missing.

Add-on binaries are verified against the sha256 the catalog carries. The only
transform is the catalog base rewrite; the shell and the per-add-on pages use
relative asset paths, so they serve unchanged under the serve path.

Incremental refresh (K2GO-441). catalog.json is the single source of truth, so
with --reuse-from <served tree> the mirror never re-transfers an unchanged file
and never re-hashes a local one. What changed is read straight from the catalog
the garden publishes (see the appdevforall/addons garden, tools/addons):

  - Download and source tarball carry a catalog sha256: reuse the served copy when the
    published sha equals the served catalog's sha; otherwise download and verify.
  - The source tarball is `git ls-files` of the add-on, so it CONTAINS the icon
    (src/main/assets/icon_*.png) and the page source. So an add-on's icon is reused
    when its tarball sha is unchanged, and its page when the tarball sha AND
    index.html are both unchanged (the page also carries the shell's hashed-asset
    chrome).
  - Shell assets have content-hashed names, so a name that already exists in the
    served tree is identical: reuse it; a new hash means a new file to download.
  - The catalog carries `generated` (a build timestamp), so a byte-identical
    catalog means the exact same build: a short-circuit then reports up-to-date
    and downloads nothing.

This is the shared mechanism for the add-ons offline gallery (K2GO-99). The
Ansible role calls it with --serve (a full mirror into "<serve>.new", then the
swap); dash-node runs the plan, aria2, --finalize-only and --swap steps for the
online update. See controller/docs/ADR-addons-offline-gallery.md and
controller/docs/ADR-K2GO-682-script-owns-the-swap.md.
"""

import argparse
import hashlib
import http.client
import json
import posixpath
import shutil
import sys
import re
import time
import urllib.request
import urllib.error
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urljoin, urlsplit

USER_AGENT = "k2go-addons-mirror/1"
TIMEOUT = 60
RETRY_PAUSES = (3, 10, 20, 40, 60)   # seconds before each retry; the last one repeats
MIN_TRIES = 3                        # for each file, also when the waiting time is used up

# The one fixed anchor, relative to the source base. Everything else is discovered.
INDEX = "index.html"

# Tags whose href/src names a static asset of the site (not a nav link).
ASSET_TAGS = {"link": "href", "script": "src", "img": "src"}


# The JSON file that a page script loads: fetch("v2/catalog.json").
PAGE_DATA = re.compile(r"""\bfetch\(\s*["'`]([^"'`$]+\.json)["'`]""")


class MirrorError(RuntimeError):
    """The published site is not what this mirror can copy. The message says what is wrong."""


class SourceDown(MirrorError):
    """No answer from the source, also after the retries."""


class AssetRefs(HTMLParser):
    """Collect href/src values from asset tags (link, script, img)."""

    def __init__(self):
        super().__init__()
        self.refs = []

    def handle_starttag(self, tag, attrs):
        attr = ASSET_TAGS.get(tag)
        if not attr:
            return
        for name, value in attrs:
            if name == attr and value:
                self.refs.append(value)


def is_local_ref(ref):
    """True for a same-site relative asset path.

    A real site asset is relative with no scheme and no leading slash
    (for example "assets/app.<hash>.js" or "../assets/styles.<hash>.css").
    Absolute URLs (fonts, analytics) and root-absolute paths (the Cloudflare
    "/cdn-cgi/..." injections) are not part of the authored site and are left out.
    """
    if not ref:
        return False
    if urlsplit(ref).scheme:
        return False
    if ref.startswith("/"):
        return False
    return True


# Cloudflare rewrites the served HTML in ways that are not part of the authored
# site and must not ship on the box:
#   - the analytics beacon script (the box does not track anyone),
#   - the email-decode helper script (a dead "/cdn-cgi/..." reference offline),
#   - an inline JS-challenge / bot-detection script that loads
#     "/cdn-cgi/challenge-platform/...",
#   - the footer mailto, replaced by an obfuscated "/cdn-cgi/l/email-protection"
#     link, and any visible email replaced by a data-cfemail hex blob.
# Remove every Cloudflare script block (inline or external) and restore the real
# emails (Cloudflare encodes an address with a one-byte XOR, so it decodes with
# no network call). The Google Fonts link is left in: it fails gracefully offline
# and works when the box is online.
SCRIPT_BLOCK = re.compile(r'<script\b.*?</script>', re.I | re.S)
CF_EMAIL_EL = re.compile(
    r'<(a|span)\b[^>]*\bdata-cfemail="([0-9a-fA-F]+)"[^>]*>.*?</\1>', re.I | re.S)
CF_EMAIL_HREF = re.compile(r'/cdn-cgi/l/email-protection(?:#([0-9a-fA-F]+))?')


def _cf_decode(hex_blob):
    """Decode a Cloudflare-obfuscated email, or None if it does not decode."""
    if not hex_blob:
        return None
    try:
        key = int(hex_blob[:2], 16)
        text = "".join(chr(int(hex_blob[i:i + 2], 16) ^ key)
                       for i in range(2, len(hex_blob), 2))
    except ValueError:
        return None
    return text if "@" in text else None


def clean_html(data):
    text = data.decode("utf-8", "replace")

    # Drop every Cloudflare script block; keep the site's own scripts.
    def drop_script(m):
        block = m.group(0)
        return "" if ("cdn-cgi" in block or "cloudflareinsights" in block) else block

    text = SCRIPT_BLOCK.sub(drop_script, text)

    # Restore an obfuscated element (visible email), then any leftover href.
    def element(m):
        email = _cf_decode(m.group(2))
        if not email:
            return m.group(0)
        if m.group(1).lower() == "a":
            return f'<a href="mailto:{email}">{email}</a>'
        return email

    def href(m):
        email = _cf_decode(m.group(1))
        return "mailto:" + email if email else m.group(0)

    text = CF_EMAIL_EL.sub(element, text)
    text = CF_EMAIL_HREF.sub(href, text)
    return text.encode("utf-8")


class Retry:
    """The waiting time that all downloads of one run share, so an outage ends the run in a known
    time and not once for each file."""

    def __init__(self, seconds):
        self.left = seconds

    def pause(self, attempt, started):
        """Wait before the next try. False when no waiting time is left and MIN_TRIES ran. The time of
        the failed try (from `started`) counts too: a source that hangs uses the waiting time as well."""
        self.left -= time.monotonic() - started
        wait = min(RETRY_PAUSES[min(attempt, len(RETRY_PAUSES) - 1)], self.left)
        if wait <= 0:
            return attempt + 1 < MIN_TRIES
        self.left -= wait
        time.sleep(wait)
        return True


def fetch(url, retry, method="GET"):
    """(body, Content-Length or None). A 4xx answer is final; any other failure is tried again."""
    attempt = 0
    while True:
        started = time.monotonic()
        try:
            req = urllib.request.Request(url, method=method, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                length = r.headers.get("Content-Length")
                return r.read(), int(length) if length is not None else None
        except urllib.error.HTTPError as e:
            if 400 <= e.code < 500 and e.code not in (408, 429):
                raise MirrorError(f"HTTP {e.code}: {url}") from e
            last = e
        except (OSError, http.client.HTTPException) as e:
            last = e
        if not retry.pause(attempt, started):
            raise SourceDown(f"no answer after {attempt + 1} tries: {url}: {last}")
        attempt += 1


def asset_refs(html_bytes, page_url):
    """Absolute URLs of the local assets referenced by one HTML page."""
    parser = AssetRefs()
    parser.feed(html_bytes.decode("utf-8", "replace"))
    out = []
    for ref in parser.refs:
        if is_local_ref(ref):
            out.append(urljoin(page_url, ref))
    return out


def rel_to_base(url, source_base):
    """Path of url under source_base, or None if it is not under it."""
    if not url.startswith(source_base + "/"):
        return None
    return url[len(source_base) + 1:]


def sha256_of(data):
    h = hashlib.sha256()
    h.update(data)
    return h.hexdigest()


def page_catalog(index_bytes, read):
    """Path of the catalog that the page reads, relative to the site base (K2GO-657).

    `read(rel)` returns the bytes of a page script. The page must load exactly one JSON file:
    any other number means that the page changed, and this mirror must change with it.
    """
    root = "http://site/"
    found = set()
    for url in asset_refs(index_bytes, root + INDEX):
        rel = rel_to_base(url, root.rstrip("/"))
        if rel and rel.split("?")[0].endswith(".js"):
            for name in PAGE_DATA.findall(read(rel).decode("utf-8", "replace")):
                found.add(name)
    if len(found) != 1:
        raise MirrorError("the page must load one catalog; its scripts load "
                          + (", ".join(sorted(found)) or "no JSON file")
                          + ". The page changed: adapt mirror_addons.py")
    name = found.pop()
    rel = posixpath.normpath(name)      # the browser resolves it on the page URL
    if not is_local_ref(name) or rel.startswith(".."):
        raise MirrorError(f"the page loads its catalog from outside the site: {name}")
    return rel


def parse_catalog(data, name):
    """The add-ons of one catalog. An empty or unreadable catalog is an error."""
    try:
        addons = json.loads(data)["addons"]
    except (ValueError, KeyError, TypeError) as e:
        raise MirrorError(f"{name} is not a catalog with an 'addons' list: {e!r}") from e
    if not isinstance(addons, list) or not addons:
        raise MirrorError(f"{name} lists no add-ons")
    return addons


def addon_files(addon, base, name):
    """The files of one add-on: [(key, path relative to the base, sha256, size)].

    sha256 and size are None for the icons and the page. A template has no sourceTarball; every
    other file is required. A URL outside the base would not work offline, so it is an error.
    """
    slug = addon.get("slug") or "?"
    out = []

    def add(key, url, sha=None, size=None):
        rel = rel_to_base(url, base) if isinstance(url, str) else None
        if not rel or ".." in rel.split("/"):
            raise MirrorError(f"{name}: add-on '{slug}': {key} is missing or not under {base}: {url}")
        out.append((key, rel, sha, size))

    for key in ("download", "sourceTarball"):
        entry = addon.get(key)
        if entry is None and key == "sourceTarball":
            continue
        entry = entry or {}
        if not entry.get("sha256") or entry.get("size") is None:
            raise MirrorError(f"{name}: add-on '{slug}': {key} has no sha256 or no size")
        add(key, entry.get("url"), entry["sha256"], entry["size"])
    for key in ("iconUrl", "iconDarkUrl", "pageUrl"):
        add(key, addon.get(key))
    return out


def served_catalog_shas(reuse_from):
    """{slug: {key: sha256}} from the served tree, or an empty map.

    Reads every catalog version in the tree, so a box with the v1 catalog of an older mirror keeps
    its files. The base rewrite does not touch the sha256 values, so the served shas compare
    directly to the published ones: catalog against catalog, never a local file re-hash (K2GO-441).
    """
    out = {}
    if reuse_from is None:
        return out
    for path in sorted(reuse_from.glob("*/catalog.json")):
        try:
            addons = json.loads(path.read_text(encoding="utf-8")).get("addons", [])
        except (OSError, ValueError, AttributeError):
            continue
        for addon in addons:
            out[addon.get("slug")] = {key: (addon.get(key) or {}).get("sha256")
                                      for key in ("download", "sourceTarball")}
    return out


def build_plan(source_base, catalog_rel, addons, served, index_unchanged, index_bytes):
    """The paths to mirror, their expected sha/size, and which may be reused.

    Driven only by the catalog (every per-add-on file) and index.html (its own
    shell assets). reuse_ok[rel] is True when the catalog proves the served copy is
    current, so the loop copies it instead of downloading.
    """
    paths = {INDEX, catalog_rel}
    sha = {}            # site-relative path -> expected sha256 (hashed binaries)
    size = {}           # site-relative path -> expected size (hashed binaries)
    reuse_ok = {INDEX: index_unchanged, catalog_rel: False}

    for addon in addons:
        have = served.get(addon.get("slug"), {})
        files = addon_files(addon, source_base, catalog_rel)
        unchanged = {key: have.get(key) == want for key, _, want, _ in files if want}
        # Icon + page live inside the source tarball (git ls-files of the add-on), so the tarball
        # sha covers them; the page also carries the shell chrome. No tarball: no proof, no reuse.
        tar_unchanged = unchanged.get("sourceTarball", False)
        for key, rel, want_sha, want_size in files:
            paths.add(rel)
            if want_sha:
                sha[rel], size[rel], reuse_ok[rel] = want_sha, want_size, unchanged[key]
            else:
                reuse_ok[rel] = tar_unchanged and (key != "pageUrl" or index_unchanged)

    # Shell assets, from index.html's own tags. Their names carry a content hash,
    # so one that already exists in the served tree is identical: reuse it. Only index.html
    # is crawled: the garden publishes just the shared hashed chrome plus each add-on's png
    # and html, so the per-add-on pages carry no local asset that index.html does not already
    # name; crawling them would mean fetching every page, which defeats the page reuse.
    for ref in asset_refs(index_bytes, f"{source_base}/{INDEX}"):
        rel = rel_to_base(ref, source_base)
        if rel:
            paths.add(rel); reuse_ok.setdefault(rel, True)

    return paths, sha, size, reuse_ok


def check_tree(serve_base, out, skip=()):
    """Problems of a mirrored tree, as text lines (K2GO-657). Empty = the gallery can show.

    Follows the path of the browser: index.html, its script, the catalog that the script loads,
    and every file that the catalog names. The sha256 was checked at the download, so this reads
    only the size. `skip` holds the paths that a test run did not download.
    """
    serve_base = serve_base.rstrip("/")
    out = Path(out)
    problems = []
    try:
        index_bytes = (out / INDEX).read_bytes()
        rel = page_catalog(index_bytes, lambda r: (out / r).read_bytes())
        wanted = {r: None for r in (rel_to_base(u, serve_base) for u in
                                    asset_refs(index_bytes, f"{serve_base}/{INDEX}")) if r}
        for addon in parse_catalog((out / rel).read_bytes(), rel):
            wanted.update({r: n for _, r, _, n in addon_files(addon, serve_base, rel)})
    except (OSError, MirrorError) as e:
        return [str(e)]
    for rel, size in sorted(wanted.items()):
        if rel in skip:
            continue
        try:
            have = (out / rel).stat().st_size
        except OSError:
            problems.append(f"MISSING {rel}")
            continue
        if have == 0 or (size is not None and have != size):
            problems.append(f"SIZE {rel}: {have}, want {size if size is not None else 'not 0'}")
    return problems


def _stage(source_base, serve_base, out, reuse_from, heavy_sink, limit_large, log, retry,
           size_only=False):
    """Stage the gallery into `out` and return a result dict (the single staging core).

    Fetches the small files (index, catalog, icons, pages, shell), Cloudflare-cleans the
    HTML, copies what the catalog proves is reusable, and rewrites the catalog base. When `heavy_sink`
    is not None, a verified binary that would be downloaded (.cgp / source tarball) is NOT fetched:
    its (url, rel, sha256, size) is appended to `heavy_sink` so a caller can hand it to aria2 (K2GO-443).
    All human output goes through `log(msg, err=False)` so a caller can route it off stdout. Returns
    {up_to_date, downloaded, reused, failed, headed}, where headed is the set of paths that were only
    HEAD-checked; on the same-build short-circuit only up_to_date is meaningful.
    K2GO-682: with `size_only`, stop after the plan, write nothing, and return {up_to_date, bytes}, where
    bytes is the size of the verified binaries that a plan would give to aria2."""
    source_base = source_base.rstrip("/")
    serve_base = serve_base.rstrip("/")
    out = Path(out) if out is not None else None
    reuse_from = Path(reuse_from) if reuse_from else None

    index_bytes, _ = fetch(f"{source_base}/{INDEX}", retry)
    catalog_rel = page_catalog(index_bytes, lambda rel: fetch(f"{source_base}/{rel}", retry)[0])
    catalog_bytes, _ = fetch(f"{source_base}/{catalog_rel}", retry)
    addons = parse_catalog(catalog_bytes, catalog_rel)
    rewritten_catalog = catalog_bytes.decode("utf-8").replace(source_base, serve_base)

    # K2GO-441: same published build when the served catalog is byte-identical (the catalog carries a
    # `generated` build timestamp). Computed here, but the short-circuit below ALSO requires every planned
    # file to be present, so a file lost out-of-band (interrupted swap, disk) still re-downloads.
    catalog_same = False
    if reuse_from is not None:
        try:
            catalog_same = (reuse_from / catalog_rel).read_text(encoding="utf-8") == rewritten_catalog
        except OSError:
            catalog_same = False   # no served catalog yet: fall through to a full mirror.

    served = served_catalog_shas(reuse_from)

    # index.html drives the shell plan and the page-chrome reuse. The served copy
    # is already Cloudflare-cleaned, so compare it to the cleaned published bytes.
    cleaned_index = clean_html(index_bytes)
    index_unchanged = False
    if reuse_from is not None:
        try:
            index_unchanged = (reuse_from / INDEX).read_bytes() == cleaned_index
        except OSError:
            index_unchanged = False

    paths, sha, size, reuse_ok = build_plan(
        source_base, catalog_rel, addons, served, index_unchanged, index_bytes)

    # K2GO-443: presence-aware same-build short-circuit. Up to date ONLY when the published build is
    # unchanged AND every planned file is still present in the served tree, so a missing/corrupt file
    # re-downloads instead of being reported up-to-date (build-assets' short-circuit is likewise
    # presence-aware). Reads are cheap here; the expensive staging copy is what this still skips.
    if (reuse_from is not None and catalog_same and index_unchanged
            and all((reuse_from / rel).is_file() for rel in paths)):
        return {"up_to_date": True, "downloaded": 0, "reused": 0, "failed": 0, "headed": set()}
    if size_only:
        return {"up_to_date": False, "bytes": sum(
            size.get(rel) or 0 for rel in paths
            if rel in sha and not (reuse_ok.get(rel) and reuse_from is not None
                                   and (reuse_from / rel).is_file()))}

    out.mkdir(parents=True, exist_ok=True)
    log(f"plan: {len(paths)} files, {len(sha)} verified binaries, "
        f"{len(addons)} add-ons from {catalog_rel}")

    downloaded = reused = failed = 0
    headed = set()

    for rel in sorted(paths):
        url = f"{source_base}/{rel}"
        dest = out / rel
        dest.parent.mkdir(parents=True, exist_ok=True)

        # Anchors fetched in hand: the catalog (rewritten at the end) and index.html.
        if rel == catalog_rel:
            dest.write_bytes(catalog_bytes)
            downloaded += 1
            continue
        if rel == INDEX:
            if reuse_ok.get(INDEX) and reuse_from is not None and (reuse_from / INDEX).is_file():
                shutil.copyfile(reuse_from / INDEX, dest)
                reused += 1
            else:
                dest.write_bytes(cleaned_index)
                downloaded += 1
            continue

        # Reuse what the catalog proves is current, straight from the served tree.
        if reuse_ok.get(rel) and reuse_from is not None and (reuse_from / rel).is_file():
            shutil.copyfile(reuse_from / rel, dest)
            reused += 1
            continue

        # K2GO-443: defer a verified binary (.cgp / .cgt / tarball) to aria2 instead of fetching its body
        # here, so the heavy download gets resume / pause / retry. aria2 verifies it by checksum=sha-256.
        if heavy_sink is not None and rel in sha:
            heavy_sink.append((url, rel, sha[rel], size.get(rel)))
            continue

        # Test only: HEAD a big binary instead of pulling its body.
        if limit_large and size.get(rel) and size[rel] > limit_large:
            headed.add(rel)
            try:
                _, length = fetch(url, retry, method="HEAD")
            except SourceDown:
                raise
            except MirrorError as e:
                length = str(e)
            ok = length is None or length == size[rel]
            log(f"  HEAD {rel} ({size[rel]} B): {'ok' if ok else f'MISMATCH ({length})'}", err=not ok)
            if not ok:
                failed += 1
            continue

        try:
            data, _ = fetch(url, retry)
        except SourceDown:
            raise       # the waiting time of the run is used up: do not try every other file
        except MirrorError as e:
            failed += 1
            log(f"  FAIL {rel}: {e}", err=True)
            continue
        if rel in sha:
            got = sha256_of(data)
            if got != sha[rel]:
                failed += 1
                log(f"  SHA MISMATCH {rel}: got {got[:12]} "
                    f"want {sha[rel][:12]}", err=True)
                continue
            if len(data) != size[rel]:
                failed += 1
                log(f"  SIZE MISMATCH {rel}: got {len(data)} "
                    f"want {size[rel]}", err=True)
                continue
        if rel.endswith(".html"):
            data = clean_html(data)
        dest.write_bytes(data)
        downloaded += 1
        if downloaded % 10 == 0 or rel in sha:
            tag = " (verified)" if rel in sha else ""
            log(f"  GET  {rel} ({len(data)} B){tag}")

    # The one transform: point the catalog at the local serve base.
    (out / catalog_rel).write_text(rewritten_catalog, encoding="utf-8")
    log(f"rewrote catalog base: {source_base} -> {serve_base}")

    return {"up_to_date": False, "downloaded": downloaded, "reused": reused,
            "failed": failed, "headed": headed}


def mirror(source_base, serve_base, out, reuse_from=None, limit_large=0,
           verbose=True, retry_wait=0):
    """Full in-process mirror (bake and the legacy refresh wrapper). Prints the same stdout as before:
    progress when verbose, then 'result: up-to-date' or the 'done: ...' summary the wrapper parses."""
    def log(msg, err=False):
        if err:
            print(msg, file=sys.stderr)
        elif verbose:
            print(msg)

    res = _stage(source_base, serve_base, out, reuse_from, None, limit_large, log,
                 Retry(retry_wait))
    if res["up_to_date"]:
        print("result: up-to-date")
        print("done: 0 downloaded, 0 reused, 0 failed")
        return True
    problems = check_tree(serve_base, out, skip=res["headed"])
    for line in problems:
        log(f"  {line}", err=True)
    tail = f", {len(res['headed'])} head-checked" if res["headed"] else ""
    print(f"done: {res['downloaded']} downloaded, {res['reused']} reused{tail}, "
          f"{res['failed']} failed")
    return res["failed"] == 0 and not problems


def aria2_input(source_base, serve_base, out, reuse_from=None, retry_wait=0):
    """K2GO-443: stage everything except the heavy verified binaries into `out`, and print an aria2
    input-file (the .cgp / tarball downloads) to STDOUT for the durable job runner. Line 1 is a status
    marker: '#status=uptodate' (same build: keep the live tree, do not swap) or '#status=stage bytes=N'
    (out is staged; N is the size of the downloads; the lines after are the aria2 input). The input body
    may be EMPTY when only small files changed: the runner must still finalize and swap. Heavy entries use an absolute per-entry dir= plus
    a basename out= (aria2 drops a subdir in out=), and checksum=sha-256 so aria2 verifies each file.
    All human logs go to stderr so stdout carries only the marker and the input."""
    def log(msg, err=False):
        print(msg, file=sys.stderr)

    heavy = []
    res = _stage(source_base, serve_base, out, reuse_from, heavy, 0, log, Retry(retry_wait))
    if res["up_to_date"]:
        print("#status=uptodate")
        return True
    lines = [f"#status=stage bytes={sum(size for _, _, _, size in heavy)}"]
    out = Path(out)
    for url, rel, want_sha, _ in heavy:
        p = Path(rel)
        lines.append(url)
        lines.append(f"  dir={out}/{p.parent}")
        lines.append(f"  out={p.name}")
        lines.append(f"  checksum=sha-256={want_sha}")
    sys.stdout.write("\n".join(lines) + "\n")
    return res["failed"] == 0


def size_only(source_base, serve_base, reuse_from=None, retry_wait=0):
    """K2GO-682: print only the status marker of --print-aria2-input, with the size of the downloads,
    and write nothing. The app asks for it before an update on mobile data."""
    res = _stage(source_base, serve_base, None, reuse_from, None, 0,
                 lambda msg, err=False: print(msg, file=sys.stderr), Retry(retry_wait), size_only=True)
    print("#status=uptodate" if res["up_to_date"] else f"#status=stage bytes={res['bytes']}")
    return True


def finalize(serve_base, out):
    """K2GO-443: check the staged tree after aria2 downloaded the heavy binaries. The small files and
    the catalog base-rewrite were already staged by --print-aria2-input, and aria2 verified each heavy
    file by its sha-256."""
    problems = check_tree(serve_base, out)
    for line in problems:
        print(f"  {line}", file=sys.stderr)
    print(f"done: {len(problems)} problems")
    return not problems


# K2GO-682: the stage folder and the swap belong to the script, so the role run and the live job
# replace the served folder in the same way. The new tree is built in "<serve>.new"; the swap moves the
# served tree to "<serve>.old", moves the stage in, and removes the old tree. A failure at any step
# leaves the old files served.
def stage_of(serve):
    return Path(f"{Path(serve)}.new")


def restore_served(serve):
    """A process that stopped between the two renames of a swap left no served tree, only
    "<serve>.old": put it back."""
    serve, old = Path(serve), Path(f"{serve}.old")
    if not serve.exists() and old.is_dir():
        old.rename(serve)


def swap(serve):
    """Put the staged tree "<serve>.new" in place of the served tree "<serve>"."""
    serve = Path(serve)
    stage, old = stage_of(serve), Path(f"{serve}.old")
    restore_served(serve)
    if not stage.is_dir():
        raise MirrorError(f"nothing staged in {stage}")
    for leftover in [stage / ".aria2-input", *stage.rglob("*.aria2")]:
        leftover.unlink(missing_ok=True)
    shutil.rmtree(old, ignore_errors=True)
    if serve.exists():
        serve.rename(old)
    try:
        stage.rename(serve)
    except OSError:
        if not serve.exists() and old.is_dir():
            old.rename(serve)
        raise
    shutil.rmtree(old, ignore_errors=True)
    print(f"swapped {stage} -> {serve}")


def mirror_and_swap(source_base, serve_base, serve, limit_large=0, verbose=True, retry_wait=0):
    """K2GO-682: the role run. Mirror into "<serve>.new" with the served tree as the reuse source,
    then swap. Up to date: nothing is staged and the served tree stays. A failure keeps the served
    tree. A stage left by an earlier run is removed first: it is not a complete tree, and this run
    reuses from the served tree only."""
    stage = stage_of(serve)
    restore_served(serve)
    shutil.rmtree(stage, ignore_errors=True)
    ok = mirror(source_base, serve_base, stage, reuse_from=serve, limit_large=limit_large,
                verbose=verbose, retry_wait=retry_wait)
    if not ok:
        return False
    if not stage.exists():          # up to date: mirror() staged nothing
        return True
    swap(serve)
    return True


def main(argv=None):
    ap = argparse.ArgumentParser(description="Mirror the add-ons gallery offline.")
    ap.add_argument("--source-base", default="https://addons.appdevforall.org",
                    help="site to mirror from")
    ap.add_argument("--serve-base", default="/code-addons",
                    help="local serve path the catalog is rewritten to")
    ap.add_argument("--out", default=None, help="output mirror directory")
    # K2GO-682: --serve names the served tree. Alone it is the role run (mirror into "<serve>.new",
    # then swap); with --swap it only swaps (the job runner, after --finalize-only).
    ap.add_argument("--serve", default=None,
                    help="the served tree: mirror into '<serve>.new' and swap it in (the role run)")
    ap.add_argument("--swap", action="store_true",
                    help="with --serve: put '<serve>.new' in place of the served tree (no download)")
    ap.add_argument("--reuse-from", default=None,
                    help="the currently served tree; reuse unchanged files from it "
                         "instead of re-downloading (K2GO-441)")
    ap.add_argument("--limit-large", type=int, default=0,
                    help="test only: HEAD files larger than this many bytes "
                         "instead of downloading them (0 = download all)")
    # K2GO-443: the durable job engine downloads the heavy binaries with aria2 (resume / pause / retry),
    # so the mirror splits into a plan step and a verify step. --print-aria2-input stages the small files
    # and prints the aria2 input for the .cgp / tarballs; --finalize-only verifies them after aria2 runs.
    ap.add_argument("--print-aria2-input", action="store_true",
                    help="stage the small files and print an aria2 input-file for the heavy binaries "
                         "(for the job runner); stdout is a status marker plus the input")
    ap.add_argument("--size-only", action="store_true",
                    help="K2GO-682: print the status marker with the download size; stage nothing")
    ap.add_argument("--finalize-only", action="store_true",
                    help="verify the aria2-downloaded binaries are present in --out (used after the "
                         "job-engine download); no download")
    ap.add_argument("--retry-wait", type=int, default=15,
                    help="seconds that the run may wait in total for a source that does not answer "
                         "(the bake role passes more)")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args(argv)
    if args.swap and not args.serve:
        ap.error("--swap needs --serve")
    if not args.out and not args.size_only and (args.print_aria2_input or args.finalize_only or not args.serve):
        ap.error("--out is required")

    try:
        if args.reuse_from and not args.size_only:
            restore_served(args.reuse_from)   # repair a stopped swap before the plan reads the tree
        if args.swap:
            swap(args.serve)
            ok = True
        elif args.size_only:
            ok = size_only(args.source_base, args.serve_base, reuse_from=args.reuse_from,
                           retry_wait=args.retry_wait)
        elif args.serve and not (args.print_aria2_input or args.finalize_only):
            ok = mirror_and_swap(args.source_base, args.serve_base, args.serve,
                                 limit_large=args.limit_large, verbose=not args.quiet,
                                 retry_wait=args.retry_wait)
        elif args.print_aria2_input:
            ok = aria2_input(args.source_base, args.serve_base, args.out,
                             reuse_from=args.reuse_from, retry_wait=args.retry_wait)
        elif args.finalize_only:
            ok = finalize(args.serve_base, args.out)
        else:
            ok = mirror(args.source_base, args.serve_base, args.out,
                        reuse_from=args.reuse_from, limit_large=args.limit_large,
                        verbose=not args.quiet, retry_wait=args.retry_wait)
    except (MirrorError, OSError) as e:
        print(f"mirror_addons: {e}", file=sys.stderr)
        return 1
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
