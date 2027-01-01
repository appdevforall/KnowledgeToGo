#!/usr/bin/env python3
"""Mirror the Code on the Go build assets for offline serving (K2GO-437).

Download the Code on the Go build environment (Gradle, the Gradle API, the
offline Maven repository, the Android SDK, the terminal bootstrap, the
documentation database, and the project templates) from a source base into a
local directory, and generate a static browse page. NGINX serves the result at
http://box/code-assets so a device on the local network can read the files with
no internet.

Unlike the add-ons gallery (K2GO-99), the build-assets site has no catalog: it
is a flat set of files, each with a sibling "<name>.md5". So the download set
comes from a committed manifest (code_assets_manifest.json: the path, title, and
description of every asset), and integrity plus change detection use that ".md5".

Incremental refresh. With --reuse-from <served tree> the mirror never
re-downloads an unchanged file and never re-hashes a local one: it compares the
published ".md5" against the ".md5" already served. A file whose published md5
equals the served md5 is copied from the served tree; any other file is
downloaded and verified against its published md5. When every file reuses and
the generated page is unchanged, a short-circuit reports up-to-date and builds
no staging, so the served tree stays.

Stage and swap (K2GO-682). The role calls it with --serve: a full mirror into
"<serve>.new", then the swap. dash-node runs the plan (--print-aria2-input),
aria2, --finalize-only and --swap for the online update. Both paths replace the
served tree in the same way, and a failure leaves the old files served.

Source. The source base is the --source-base argument (the role passes
code_assets_source_base). The assets live on Cloudflare R2, served from the public
custom domain dev-assets.appdevforall.org (K2GO-474); only the base moved off the old
appdevforall.org/dev-assets host, the manifest paths and the .md5 layout are unchanged.

See controller/docs/ADR-code-assets-offline-build-env.md and
controller/docs/ADR-K2GO-682-script-owns-the-swap.md.
"""

import argparse
import hashlib
import html
import http.client
import json
import shutil
import sys
import time
import urllib.request
import urllib.error
import urllib.parse
from pathlib import Path

USER_AGENT = "k2go-code-assets-mirror/1"
TIMEOUT = 60
RETRY_PAUSES = (3, 10, 20, 40, 60)   # seconds before each retry; the last one repeats
MIN_TRIES = 3                        # for each file, also when the waiting time is used up

INDEX = "index.html"
MANIFEST_DEFAULT = Path(__file__).resolve().parent / "code_assets_manifest.json"

# Category display order on the browse page. A category the manifest adds later
# that is not listed here still renders, after these, in first-seen order.
CATEGORY_ORDER = [
    "Gradle", "Android SDK", "Terminal bootstrap",
    "Maven repository", "Documentation", "Templates",
]

# Teal brand glyph (a package of build parts), used as the page favicon and the
# header logo, so the LAN-served site is not iconless (K2GO-437). currentColor is
# set by CSS for the header; the favicon carries an explicit teal.
LOGO_SVG = (
    '<svg viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg" '
    'aria-hidden="true">'
    '<path d="M12 2 3 7v10l9 5 9-5V7l-9-5Z" stroke="{color}" stroke-width="1.6" '
    'stroke-linejoin="round"/>'
    '<path d="M3 7l9 5 9-5M12 12v10" stroke="{color}" stroke-width="1.6" '
    'stroke-linejoin="round"/>'
    '<path d="M9.5 9.2 8 10.7l1.5 1.5M14.5 9.2 16 10.7l-1.5 1.5" stroke="{color}" '
    'stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"/>'
    '</svg>'
)


class MirrorError(RuntimeError):
    """The source cannot give this file. The message says why."""


class SourceDown(MirrorError):
    """No answer from the source, also after the retries."""


class Retry:
    """The waiting time that all downloads of one run share, so an outage ends the run in a known
    time and not once for each file. The same class as in mirror_addons.py: each role is copied to
    the box on its own."""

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
    """The body (GET), or the Content-Length as an int, -1 when not given (HEAD). A 4xx answer is
    final; any other failure is tried again."""
    attempt = 0
    while True:
        started = time.monotonic()
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT}, method=method)
            with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                if method == "HEAD":
                    length = r.headers.get("Content-Length")
                    return int(length) if length and length.isdigit() else -1
                return r.read()
        except urllib.error.HTTPError as e:
            if 400 <= e.code < 500 and e.code not in (408, 429):
                raise MirrorError(f"HTTP {e.code}: {url}") from e
            last = e
        except (OSError, http.client.HTTPException) as e:
            last = e
        if not retry.pause(attempt, started):
            raise SourceDown(f"no answer after {attempt + 1} tries: {url}: {last}")
        attempt += 1


def md5_of(data):
    h = hashlib.md5()
    h.update(data)
    return h.hexdigest()


def parse_md5(text):
    """The hash from an md5 file. The file is '<hash>' or '<hash>  <name>'."""
    for token in text.split():
        t = token.strip().lower()
        if len(t) == 32 and all(c in "0123456789abcdef" for c in t):
            return t
    return None


def published_md5(source_base, path, retry):
    """The md5 the source publishes for <path>, or None when it publishes none."""
    try:
        return parse_md5(fetch(f"{source_base}/{path}.md5", retry).decode("utf-8", "replace"))
    except SourceDown:
        raise
    except MirrorError:
        return None


def served_md5(reuse_from, path):
    """The md5 of the served copy of <path>, read from its mirrored .md5 sidecar."""
    if reuse_from is None:
        return None
    try:
        return parse_md5((reuse_from / f"{path}.md5").read_text(encoding="utf-8"))
    except OSError:
        return None


def load_manifest(manifest_path):
    data = json.loads(Path(manifest_path).read_text(encoding="utf-8"))
    assets = data.get("assets", [])
    for a in assets:
        if not a.get("path"):
            raise ValueError("manifest entry without a 'path'")
    if not assets:
        raise ValueError("the manifest lists no assets")
    return assets


def human_size(n):
    if n is None:
        return ""
    units = ["B", "KiB", "MiB", "GiB"]
    size = float(n)
    for u in units:
        if size < 1024 or u == units[-1]:
            return f"{size:.0f} {u}" if u == "B" else f"{size:.1f} {u}"
        size /= 1024
    return f"{n} B"


def _ordered_categories(assets):
    seen = [a.get("category") or "Other" for a in assets]
    extra = [c for c in dict.fromkeys(seen) if c not in CATEGORY_ORDER]
    return [c for c in CATEGORY_ORDER if c in seen] + extra


def build_index(assets, sizes, serve_base):
    """The self-contained browse page, deterministic for the same inputs."""
    teal = "#0f6e63"
    favicon = ("data:image/svg+xml;utf8," +
               urllib.parse.quote(LOGO_SVG.format(color=teal)))
    header_logo = LOGO_SVG.format(color="currentColor")

    def card(a):
        path = a["path"]
        title = html.escape(a.get("title") or path)
        desc = html.escape(a.get("description") or "")
        badge = ""
        if a.get("abi") == "v8":
            badge = '<span class="badge">64-bit</span>'
        elif a.get("abi") == "v7":
            badge = '<span class="badge">32-bit</span>'
        size = human_size(sizes.get(path))
        size_html = f'<span class="size">{size}</span>' if size else ""
        href = html.escape(path)
        return (
            '      <li class="asset">\n'
            f'        <div class="asset-head"><span class="asset-title">{title}</span>'
            f'{badge}</div>\n'
            f'        <p class="asset-desc">{desc}</p>\n'
            '        <div class="asset-foot">\n'
            f'          <a class="dl" href="{href}" download>Download</a>\n'
            f'          <button class="copy" data-path="{href}" type="button">Copy link</button>\n'
            f'          {size_html}\n'
            '        </div>\n'
            '      </li>\n'
        )

    ordered = [a for cat in _ordered_categories(assets)
               for a in assets if (a.get("category") or "Other") == cat]
    items = "".join(card(a) for a in ordered)

    css = """
:root{color-scheme:light dark;
  --bg:#f4f1ea;--card:#ffffff;--ink:#1b1b1b;--muted:#5a5a52;--line:#e2ddd2;
  --accent:#0f6e63;--badge:#eef2f0;--badge-ink:#2a5c55;}
@media (prefers-color-scheme:dark){:root{
  --bg:#14130f;--card:#1e1d19;--ink:#ececec;--muted:#a8a69c;--line:#2d2b25;
  --accent:#5fd0c2;--badge:#23302d;--badge-ink:#9fe0d6;}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--ink);
  font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;line-height:1.5}
.wrap{max-width:900px;margin:0 auto;padding:16px}
header.top{display:flex;gap:14px;align-items:flex-start;padding:8px 0 16px}
header.top .logo{width:40px;height:40px;color:var(--accent);flex:0 0 auto}
header.top .logo svg{width:40px;height:40px}
header.top h1{margin:0;font-size:1.5rem}
header.top p{margin:4px 0 0;color:var(--muted);max-width:60ch}
ul.assets{list-style:none;margin:0;padding:0;display:grid;gap:12px;
  grid-template-columns:repeat(auto-fill,minmax(260px,1fr))}
.asset{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:14px;
  display:flex;flex-direction:column}
.asset-head{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.asset-title{font-weight:600}
.badge{font-size:.72rem;padding:2px 8px;border-radius:999px;background:var(--badge);
  color:var(--badge-ink);white-space:nowrap}
.asset-desc{margin:8px 0 12px;color:var(--muted);font-size:.9rem}
.asset-foot{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:auto}
a.dl{background:var(--accent);color:#fff;text-decoration:none;font-weight:600;
  padding:6px 14px;border-radius:999px;font-size:.88rem}
button.copy{background:transparent;border:1px solid var(--line);color:var(--ink);
  padding:6px 12px;border-radius:999px;font-size:.84rem;cursor:pointer}
.size{margin-left:auto;color:var(--muted);font-size:.82rem;
  font-variant-numeric:tabular-nums}
footer{color:var(--muted);font-size:.8rem;margin:24px 0 8px}
""".strip()

    # Copy-link uses the live origin so the pasted URL is the box's own address,
    # with no IP baked into the page. Download links are plain relative hrefs and
    # work with no script.
    script = (
        "document.querySelectorAll('button.copy').forEach(function(b){"
        "b.addEventListener('click',function(){"
        "var u=location.origin+'" + serve_base + "/'+b.dataset.path;"
        "navigator.clipboard&&navigator.clipboard.writeText(u);"
        "var t=b.textContent;b.textContent='Copied';"
        "setTimeout(function(){b.textContent=t;},1200);});});"
    )

    doc = (
        '<!doctype html>\n<html lang="en">\n<head>\n'
        '<meta charset="utf-8">\n'
        '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
        '<title>Code on the Go build assets</title>\n'
        f'<link rel="icon" href="{favicon}">\n'
        f'<style>\n{css}\n</style>\n'
        '</head>\n<body>\n  <div class="wrap">\n'
        f'    <header class="top"><span class="logo">{header_logo}</span>\n'
        '      <div><h1>Code on the Go build assets</h1>\n'
        '      <p>The build environment for Code on the Go, served from this box so a '
        'device on the local network can set it up with no internet. Download a file, '
        'or use "Copy link" to get its address.</p></div>\n'
        '    </header>\n'
        f'    <ul class="assets">\n{items}    </ul>\n'
        '    <footer>Served offline by Knowledge to Go.</footer>\n'
        '  </div>\n'
        f'  <script>{script}</script>\n'
        '</body>\n</html>\n'
    )
    return doc.encode("utf-8")


def _staged_sizes_from(tree, assets):
    sizes = {}
    for a in assets:
        p = tree / a["path"]
        try:
            sizes[a["path"]] = p.stat().st_size
        except OSError:
            pass
    return sizes


def mirror(source_base, serve_base, out, manifest_path=MANIFEST_DEFAULT,
           reuse_from=None, plan_only=False, verbose=True, retry_wait=0):
    source_base = source_base.rstrip("/")
    serve_base = "/" + serve_base.strip("/")
    out = Path(out)
    reuse_from = Path(reuse_from) if reuse_from else None
    retry = Retry(retry_wait)
    assets = load_manifest(manifest_path)

    published = {a["path"]: published_md5(source_base, a["path"], retry) for a in assets}
    reuse_ok = {}
    for a in assets:
        p = a["path"]
        reuse_ok[p] = (
            reuse_from is not None
            and published[p] is not None
            and served_md5(reuse_from, p) == published[p]
            and (reuse_from / p).is_file()
        )

    # Same-build short-circuit: every file reuses AND the page would be identical.
    if reuse_from is not None and all(reuse_ok[a["path"]] for a in assets):
        sizes = _staged_sizes_from(reuse_from, assets)
        would_be = build_index(assets, sizes, serve_base)
        try:
            served_index_same = (reuse_from / INDEX).read_bytes() == would_be
        except OSError:
            served_index_same = False
        if served_index_same:
            print("result: up-to-date")
            print("done: 0 downloaded, 0 reused, 0 failed")
            return True

    out.mkdir(parents=True, exist_ok=True)
    if verbose:
        n_reuse = sum(1 for a in assets if reuse_ok[a["path"]])
        print(f"plan: {len(assets)} assets, {n_reuse} reusable, "
              f"{len(assets) - n_reuse} to fetch")

    downloaded = reused = failed = 0
    for a in assets:
        p = a["path"]
        dest = out / p
        dest.parent.mkdir(parents=True, exist_ok=True)

        if reuse_ok[p]:
            if not plan_only:
                shutil.copyfile(reuse_from / p, dest)
                shutil.copyfile(reuse_from / f"{p}.md5", dest.with_name(dest.name + ".md5"))
            reused += 1
            continue

        if plan_only:
            if verbose:
                print(f"  WOULD GET {p}")
            continue

        try:
            data = fetch(f"{source_base}/{p}", retry)
        except SourceDown:
            raise       # the waiting time of the run is used up: do not try every other file
        except MirrorError as e:
            failed += 1
            print(f"  FAIL {p}: {e}", file=sys.stderr)
            continue
        want = published[p]
        if want is None:
            failed += 1
            print(f"  NO MD5 {p}: source published no checksum", file=sys.stderr)
            continue
        got = md5_of(data)
        if got != want:
            failed += 1
            print(f"  MD5 MISMATCH {p}: got {got[:12]} want {want[:12]}", file=sys.stderr)
            continue
        dest.write_bytes(data)
        dest.with_name(dest.name + ".md5").write_text(f"{want}  {Path(p).name}\n",
                                                      encoding="utf-8")
        downloaded += 1
        if verbose:
            print(f"  GET  {p} ({len(data)} B, verified)")

    if plan_only:
        print(f"done: {downloaded} downloaded, {reused} reused, {failed} failed")
        return failed == 0

    sizes = _staged_sizes_from(out, assets)
    (out / INDEX).write_bytes(build_index(assets, sizes, serve_base))
    if verbose:
        print(f"wrote {INDEX} ({len(assets)} assets)")

    print(f"done: {downloaded} downloaded, {reused} reused, {failed} failed")
    return failed == 0


def aria2_input(source_base, out, manifest_path=MANIFEST_DEFAULT, reuse_from=None, retry_wait=0,
                size_only=False):
    """Emit an aria2 input-file for the files that must be DOWNLOADED (K2GO-443): per asset a URL,
    an `out=<path>` (keeps the serve-relative subdir), and `checksum=md5=<published>` so aria2 verifies
    integrity during the transfer. Files whose published .md5 still matches the served one are UNCHANGED:
    they are staged straight into `out` from the served tree (no download), exactly like the mirror's
    --reuse-from. Each asset's .md5 sidecar (the published md5) is written into `out`, so finalize()
    only builds the page. Reuse is compared by the published vs served .md5, no re-hash. A file with no
    published md5 cannot be checked, so it is an error, as in mirror() (K2GO-657).
    K2GO-682: line 1 is the same status marker as in mirror_addons.py: '#status=uptodate' when every
    file is unchanged (stage nothing, keep the served tree), else '#status=stage bytes=N', where N is the
    size of the downloads from a HEAD of each changed file (0 when the source gives no size). The lines
    after are the aria2 input. With `size_only`, print only the marker and write nothing."""
    source_base = source_base.rstrip("/")
    out = Path(out) if out is not None else None
    reuse_from = Path(reuse_from) if reuse_from else None
    retry = Retry(retry_wait)
    assets = load_manifest(manifest_path)
    published = {a["path"]: published_md5(source_base, a["path"], retry) for a in assets}
    reuse_ok = {}
    for a in assets:
        p = a["path"]
        reuse_ok[p] = (
            reuse_from is not None
            and published[p] is not None
            and served_md5(reuse_from, p) == published[p]
            and (reuse_from / p).is_file()
        )
    if all(reuse_ok[a["path"]] for a in assets):
        print("#status=uptodate")   # every file unchanged: stage nothing
        return True
    unchecked = [p for p, md5 in published.items() if md5 is None]
    for p in unchecked:
        print(f"  NO MD5 {p}: source published no checksum", file=sys.stderr)
    if unchecked:
        return False

    lines = []
    total = 0
    for a in assets:
        p = a["path"]
        dest = out / p if out is not None else None
        want = published[p]
        if size_only:
            if not reuse_ok[p]:
                try:
                    size = fetch(f"{source_base}/{p}", retry, method="HEAD")
                except SourceDown:
                    raise
                except MirrorError:
                    size = -1
                total = total + size if size >= 0 and total >= 0 else -1
            continue
        dest.parent.mkdir(parents=True, exist_ok=True)
        # Sidecar from the published md5; aria2 verifies the downloaded file matches it (checksum= below).
        dest.with_name(dest.name + ".md5").write_text(f"{want}  {Path(p).name}\n", encoding="utf-8")
        if reuse_ok[p]:
            shutil.copyfile(reuse_from / p, dest)   # unchanged: stage from the served tree, no download
        else:
            # aria2 does not reliably place a file from an out= that contains a subdir (on device it
            # wrote to the -d root, which would also collide the v7/v8 same-named files). Use an absolute
            # per-entry dir= plus a basename out=, so each file lands in its serve-relative subdir.
            try:
                size = fetch(f"{source_base}/{p}", retry, method="HEAD")
            except SourceDown:
                raise
            except MirrorError:
                size = -1     # a source that refuses HEAD: the size is not known, the GET still works
            total = total + size if size >= 0 and total >= 0 else -1
            lines.append(f"{source_base}/{p}")
            lines.append(f"  dir={out}/{Path(p).parent}")
            lines.append(f"  out={Path(p).name}")
            lines.append(f"  checksum=md5={want}")
    sys.stdout.write("\n".join([f"#status=stage bytes={max(total, 0)}"] + lines) + "\n")
    return True


def finalize(serve_base, out, manifest_path=MANIFEST_DEFAULT, verbose=True):
    """Build the browse page after the aria2 download (K2GO-443). aria2 verified each downloaded file
    against its checksum, and the .md5 sidecars were written by --print-aria2-input, so this only
    confirms each file is present and renders the page: no re-download, no re-hash."""
    serve_base = "/" + serve_base.strip("/")
    out = Path(out)
    assets = load_manifest(manifest_path)
    failed = 0
    for a in assets:
        if not (out / a["path"]).is_file():
            failed += 1
            print(f"  MISSING {a['path']}: not present after download", file=sys.stderr)
    sizes = _staged_sizes_from(out, assets)
    (out / INDEX).write_bytes(build_index(assets, sizes, serve_base))
    if verbose:
        print(f"wrote {INDEX} ({len(assets)} assets)")
    print(f"done: {len(assets) - failed} present, {failed} missing")
    return failed == 0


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


def mirror_and_swap(source_base, serve_base, serve, manifest_path=MANIFEST_DEFAULT, verbose=True,
                    retry_wait=0):
    """K2GO-682: the role run. Mirror into "<serve>.new" with the served tree as the reuse source,
    then swap. Up to date: nothing is staged and the served tree stays. A failure keeps the served
    tree. A stage left by an earlier run is removed first: it is not a complete tree, and this run
    reuses from the served tree only."""
    stage = stage_of(serve)
    restore_served(serve)
    shutil.rmtree(stage, ignore_errors=True)
    ok = mirror(source_base, serve_base, stage, manifest_path=manifest_path, reuse_from=serve,
                verbose=verbose, retry_wait=retry_wait)
    if not ok:
        return False
    if not stage.exists():          # up to date: mirror() staged nothing
        return True
    swap(serve)
    return True


def main(argv=None):
    ap = argparse.ArgumentParser(description="Mirror the Code on the Go build assets.")
    ap.add_argument("--source-base", default="https://dev-assets.appdevforall.org",
                    help="site to mirror from (R2 custom domain; the role passes code_assets_source_base)")
    ap.add_argument("--serve-base", default="/code-assets",
                    help="local serve path, used for the copy-link URLs on the page")
    ap.add_argument("--manifest", default=str(MANIFEST_DEFAULT),
                    help="asset manifest (paths, titles, descriptions)")
    ap.add_argument("--out", default=None, help="output mirror directory")
    # K2GO-682: --serve names the served tree. Alone it is the role run (mirror into "<serve>.new",
    # then swap); with --swap it only swaps (the job runner, after --finalize-only).
    ap.add_argument("--serve", default=None,
                    help="the served tree: mirror into '<serve>.new' and swap it in (the role run)")
    ap.add_argument("--swap", action="store_true",
                    help="with --serve: put '<serve>.new' in place of the served tree (no download)")
    ap.add_argument("--reuse-from", default=None,
                    help="the currently served tree; reuse unchanged files from it "
                         "instead of re-downloading (compared by the published .md5)")
    ap.add_argument("--plan-only", action="store_true",
                    help="test only: fetch the .md5 set and report the plan, "
                         "download no large file and write no page")
    # K2GO-443: the durable job engine downloads the assets with aria2 (resilient: percent, pause,
    # resume, retry), then calls --finalize-only to verify and build the page. --print-aria2-input
    # hands the runner the url+out list from this one source (manifest + base).
    ap.add_argument("--print-aria2-input", action="store_true",
                    help="print an aria2 input-file (url + out=path per asset) for the job runner")
    ap.add_argument("--size-only", action="store_true",
                    help="K2GO-682: print the status marker with the download size; stage nothing")
    ap.add_argument("--finalize-only", action="store_true",
                    help="verify already-downloaded files (by the published .md5) and write the page, "
                         "without downloading (used after the aria2 job-engine download)")
    ap.add_argument("--retry-wait", type=int, default=15,
                    help="seconds that the run may wait in total for a source that does not answer "
                         "(the bake role passes more)")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args(argv)

    try:
        return run(ap, args)
    except (MirrorError, ValueError, OSError) as e:
        print(f"mirror_code_assets: {e}", file=sys.stderr)
        return 1


def run(ap, args):
    """One run with the parsed arguments. Returns the exit code."""
    if args.reuse_from and not args.size_only:
        restore_served(args.reuse_from)   # repair a stopped swap before the plan reads the tree
    if args.swap:
        if not args.serve:
            ap.error("--swap needs --serve")
        swap(args.serve)
        return 0
    if args.size_only:
        return 0 if aria2_input(args.source_base, None, manifest_path=args.manifest,
                                reuse_from=args.reuse_from, retry_wait=args.retry_wait,
                                size_only=True) else 1
    if args.serve and not (args.print_aria2_input or args.finalize_only or args.plan_only):
        ok = mirror_and_swap(args.source_base, args.serve_base, args.serve,
                             manifest_path=args.manifest, verbose=not args.quiet,
                             retry_wait=args.retry_wait)
        return 0 if ok else 1
    if args.print_aria2_input:
        if not args.out:
            ap.error("--out is required for --print-aria2-input")
        return 0 if aria2_input(args.source_base, args.out,
                                manifest_path=args.manifest, reuse_from=args.reuse_from,
                                retry_wait=args.retry_wait) else 1
    if not args.out:
        ap.error("--out is required")
    if args.finalize_only:
        ok = finalize(args.serve_base, args.out, manifest_path=args.manifest, verbose=not args.quiet)
        return 0 if ok else 1
    ok = mirror(args.source_base, args.serve_base, args.out,
                manifest_path=args.manifest, reuse_from=args.reuse_from,
                plan_only=args.plan_only, verbose=not args.quiet, retry_wait=args.retry_wait)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
