#!/usr/bin/env python3
"""Get the newest phyphox from F-Droid for offline serving (K2GO-668).

phyphox (de.rwth_aachen.phyphox, GPL-3.0) publishes no APK outside the app
stores. F-Droid builds it from the source code and signs each file with its
GnuPG key. This script puts the newest F-Droid version into one folder, which
NGINX serves at http://box/phyphox/files:

  phyphox-<version>.apk            the app
  phyphox-<version>.apk.asc        the F-Droid signature of the APK
  phyphox-<version>-src.tar.gz     the source code of that version (GPL)
  phyphox-<version>-src.tar.gz.asc its F-Droid signature
  version.json                     what the page reads: version, names, sizes

Steps:
  1. Ask the F-Droid API for the newest version (a small JSON document). Ask
     again when the API is down for a short time.
  2. When --dest already has that version and its files, keep it: "result: up-to-date".
  3. Else download each file into "<dest>.new", from the first mirror that has
     it. A mirror can be behind the main repository (404) or down: try the next.
  4. Check each file against its signature with gpgv and the pinned F-Droid key.
     A file that fails the check comes from the next mirror, never from the box.
  5. Swap "<dest>.new" in.
  6. With --docs-pin and --docs-dest (K2GO-682): when the box does not serve the
     documentation package that files/docs.json pins, download it, check its
     sha256, unpack it into "<docs-dest>.new" and swap it in.
  Then "result: updated <version>" (the APK, the documentation, or both).

A failure at any step leaves the served folder as it was. One updater for every
path: the role runs it at install and 'runrole --reinstall phyphox' (and with
--docs-only when it applies the documentation), and dash-node runs it on a live
box with no Ansible (job "phyphox").

--config names files/fdroid.json, the one source of the F-Droid API URL and the
mirrors; --api and --mirror replace its values (tests). While a file downloads,
a line "progress: <step> <steps> <bytes> <total>" says how far it is (total -1
when the server sends no size).

Exit: 0 up-to-date or updated; 1 failure and no complete version is served;
2 usage error; 3 failure, and the served version stays ("result: kept").
Copyright (c) 2026 AppDevForAll.
"""

import argparse
import base64
import hashlib
import http.client
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

PACKAGE = "de.rwth_aachen.phyphox"
USER_AGENT = "k2go-phyphox-fetch/1"
TIMEOUT = 60                         # seconds with no byte: the read stops (a stall, not a slow line)
RETRY_PAUSES = (3, 10, 20, 40, 60)   # seconds before each new round of mirrors; the last one repeats
PLAN_TIMEOUT = 10                    # K2GO-682: seconds for one HEAD of the size plan (the size is only a hint)
PROGRESS_EVERY = 0.5                 # seconds between two progress lines of one file
CHUNK = 1 << 16
# What a broken connection or server gives: an OSError, or an HTTPException (a malformed answer, or
# a body shorter than its Content-Length, see http_get).
NET_ERRORS = (OSError, urllib.error.URLError, http.client.HTTPException)
VERSION_NAME = re.compile(r"[0-9A-Za-z][0-9A-Za-z._+-]{0,40}")


class FetchError(RuntimeError):
    """The sources cannot give a correct file. The message says why."""


def log(msg):
    print(msg, flush=True)


def http_get(url, sink=None, progress=None):
    """GET url. With sink, stream the body into it and return the byte count; else return the body.
    progress(bytes, total) gets the count after each block (total -1 when the size is not known)."""
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
        if sink is None:
            return resp.read()
        want = resp.headers.get("Content-Length")
        size = int(want) if want is not None and want.isdigit() else -1
        total = 0
        while True:
            block = resp.read(CHUNK)
            if not block:
                # read() returns a short body when the connection drops: count the bytes.
                if size >= 0 and total != size:
                    raise http.client.IncompleteRead(b"", size - total)
                return total
            sink.write(block)
            total += len(block)
            if progress:
                progress(total, size)


def newest_version(api_url, retry_wait):
    """(versionCode, versionName) of the version that F-Droid suggests. The API can be down for a
    short time (HTTP 5xx or 429, a timeout, no connection): ask again, with the pauses and the
    budget of the downloads. Another HTTP error or a bad answer does not heal: fail at once."""
    deadline = time.monotonic() + retry_wait
    pauses = iter(RETRY_PAUSES)
    pause = 0
    while True:
        try:
            data = json.loads(http_get(api_url))
            code = int(data["suggestedVersionCode"])
            names = {int(p["versionCode"]): p["versionName"] for p in data["packages"]}
            break
        except (*NET_ERRORS, ValueError, KeyError, TypeError) as e:
            heals = isinstance(e, NET_ERRORS)
            if isinstance(e, urllib.error.HTTPError):
                e.close()
                heals = e.code >= 500 or e.code == 429
            pause = next(pauses, pause)
            if not heals or time.monotonic() + pause > deadline:
                raise FetchError(f"could not ask F-Droid for the newest version ({api_url}): {e}") from e
            log(f"F-Droid API: {e}; ask again in {pause} s")
            time.sleep(pause)
    if code not in names:
        raise FetchError(f"F-Droid suggests version code {code}, but lists no name for it")
    # The name goes into file names and into the page: allow only a plain version string.
    if not VERSION_NAME.fullmatch(str(names[code])):
        raise FetchError(f"F-Droid gives an unexpected version name: {names[code]!r}")
    return code, names[code]


def dearmor(armored_text):
    """The binary key of an ASCII-armored OpenPGP key block (gpgv reads only the binary form)."""
    lines = armored_text.strip().splitlines()
    try:
        start = lines.index("-----BEGIN PGP PUBLIC KEY BLOCK-----")
        end = lines.index("-----END PGP PUBLIC KEY BLOCK-----")
    except ValueError as e:
        raise FetchError("the F-Droid key file is not an armored public key block") from e
    body = lines[start + 1:end]
    body = body[body.index("") + 1:] if "" in body else body    # skip the armor headers
    body = [ln for ln in body if not ln.startswith("=")]          # skip the CRC line
    return base64.b64decode("".join(body))


class Verifier:
    """Checks a file against its F-Droid signature with gpgv and the pinned key."""

    def __init__(self, key_path, workdir):
        if not shutil.which("gpgv"):
            raise FetchError("gpgv is not installed (Debian package 'gpgv')")
        self.home = Path(workdir) / "gnupg"
        self.home.mkdir(mode=0o700)
        self.keyring = self.home / "fdroid.gpg"
        self.keyring.write_bytes(dearmor(Path(key_path).read_text(encoding="ascii")))

    def good(self, path, sig_path):
        run = subprocess.run(
            ["gpgv", "--homedir", str(self.home), "--keyring", str(self.keyring.resolve()),
             str(sig_path), str(path)],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        return run.returncode == 0


def progress_line(step, steps):
    """A progress(bytes, total) function that logs at most one line each PROGRESS_EVERY seconds,
    and always the last block."""
    last = [0.0]

    def report(done, total):
        now = time.monotonic()
        if now - last[0] >= PROGRESS_EVERY or done == total:
            last[0] = now
            log(f"progress: {step} {steps} {done} {total}")
    return report


def download(name, mirrors, out_dir, verifier, retry_wait, step=(1, 1)):
    """Download <name> and <name>.asc from the first mirror that gives a file with a good signature.
    Return the path of the file. Rounds over all mirrors, with pauses, until retry_wait is used.
    step = (this file, all files) for the progress lines."""
    target, sig = out_dir / name, out_dir / (name + ".asc")
    deadline = time.monotonic() + retry_wait
    pauses = iter(RETRY_PAUSES)
    pause = 0
    tried = False
    while True:
        problems = []
        for base in mirrors:
            # The budget also stops a round: one try always runs, then no new try after the deadline.
            if tried and time.monotonic() > deadline:
                raise FetchError(f"{name}: no mirror gave a file with a good F-Droid signature "
                                 f"in {retry_wait} s")
            tried = True
            url = f"{base.rstrip('/')}/{name}"
            try:
                with open(sig, "wb") as f:
                    http_get(url + ".asc", f)
                with open(target, "wb") as f:
                    size = http_get(url, f, progress_line(*step))
            except NET_ERRORS as e:
                if isinstance(e, urllib.error.HTTPError):
                    e.close()
                problems.append(f"{base}: {getattr(e, 'code', '') or e}")
                log(f"{name}: skip {problems[-1]}")
                continue
            if verifier.good(target, sig):
                log(f"got {name} ({size} bytes) from {base}; F-Droid signature good")
                return target
            problems.append(f"{base}: bad signature")
            log(f"{name}: skip {problems[-1]}")
        log(f"{name}: no mirror gave a good file in this round")
        pause = next(pauses, pause)
        if time.monotonic() + pause > deadline:
            raise FetchError(f"{name}: no mirror gave a file with a good F-Droid signature")
        time.sleep(pause)


def plan_bytes(mirrors, names):
    """K2GO-682: the size of the files to download, from a HEAD of each file on the first mirror that
    gives every size. 0 when no mirror gives them (the size is then not known). The size is only a
    hint: a short time limit, and a mirror that does not answer in time ends the plan, so a silent
    mirror does not delay the update or the size read."""
    for base in mirrors:
        total = 0
        try:
            for name in names:
                req = urllib.request.Request(f"{base.rstrip('/')}/{name}", method="HEAD",
                                             headers={"User-Agent": USER_AGENT})
                with urllib.request.urlopen(req, timeout=PLAN_TIMEOUT) as resp:
                    size = resp.headers.get("Content-Length")
                if size is None or not size.isdigit():
                    raise ValueError(f"{name}: no size")
                total += int(size)
            return total
        except (*NET_ERRORS, ValueError) as e:
            if isinstance(e, urllib.error.HTTPError):
                e.close()
            elif isinstance(e, TimeoutError) or "timed out" in str(e):
                return 0    # a silent mirror: do not wait for the next one too
    return 0


def head_size(url):
    """K2GO-682: the Content-Length of url from a HEAD, with the short time limit of the plan. 0 when
    it is not known."""
    try:
        req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=PLAN_TIMEOUT) as resp:
            size = resp.headers.get("Content-Length")
    except NET_ERRORS as e:
        if isinstance(e, urllib.error.HTTPError):
            e.close()
        return 0
    return int(size) if size is not None and size.isdigit() else 0


def read_docs_pin(path):
    """K2GO-682: the "docs" entry of docs.json (base, commit, file, sha256), or None when no package
    is pinned yet (no sha256: the box serves the placeholder page)."""
    try:
        pin = json.loads(Path(path).read_text(encoding="utf-8"))["docs"]
        if len(pin.get("sha256") or "") != 64:
            return None
        for key in ("base", "commit", "file"):
            if not isinstance(pin[key], str) or not pin[key]:
                raise ValueError(f"no {key}")
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as e:
        raise FetchError(f"cannot read the documentation pin {path}: {e}") from e
    if "/" in pin["file"] or pin["file"].startswith("."):
        raise FetchError(f"the documentation pin names an unexpected file: {pin['file']!r}")
    return pin


def docs_url(pin):
    return f"{pin['base'].rstrip('/')}/{pin['file']}"


def docs_current(docs_dest, pin):
    """The box serves the pinned package: its build record names the pinned commit. A damaged or
    missing record counts as "not the pin", so the package installs again."""
    try:
        build = json.loads((Path(docs_dest) / "BUILD.json").read_text(encoding="utf-8"))
        return build.get("commit") == pin["commit"]
    except (OSError, ValueError, AttributeError):
        return False


def fetch_checked(url, target, want_sha256, retry_wait, step):
    """Download url to target and check its sha256. A network problem that can heal (no connection,
    a timeout, HTTP 5xx or 429) gets new tries until retry_wait is used; a wrong file fails at once."""
    deadline = time.monotonic() + retry_wait
    pauses = iter(RETRY_PAUSES)
    pause = 0
    while True:
        try:
            with open(target, "wb") as f:
                size = http_get(url, f, progress_line(*step))
            break
        except NET_ERRORS as e:
            heals = True
            if isinstance(e, urllib.error.HTTPError):
                e.close()
                heals = e.code >= 500 or e.code == 429
            pause = next(pauses, pause)
            if not heals or time.monotonic() + pause > deadline:
                raise FetchError(f"{url}: {getattr(e, 'code', '') or e}") from e
            log(f"{url}: {e}; try again in {pause} s")
            time.sleep(pause)
    got = sha256(target)
    if got != want_sha256:
        raise FetchError(f"{url}: sha256 {got}, the pin says {want_sha256}")
    return size


def install_docs(pin, docs_dest, retry_wait, step):
    """K2GO-682: serve the pinned documentation package at docs_dest. The package holds BUILD.json,
    LICENSES/ and site/; the site goes to the top of the folder, the build record and the license
    texts next to it. A failure leaves the served folder as it was."""
    dest = Path(docs_dest)
    stage = dest.with_name(dest.name + ".new")
    shutil.rmtree(stage, ignore_errors=True)
    stage.mkdir(parents=True)
    try:
        with tempfile.TemporaryDirectory() as work:
            pkg = Path(work) / pin["file"]
            size = fetch_checked(docs_url(pin), pkg, pin["sha256"], retry_wait, step)
            try:
                with tarfile.open(pkg, "r:gz") as tar:
                    tar.extractall(stage, filter="data")    # no member outside the stage, no links out
            except (tarfile.TarError, OSError, EOFError) as e:
                raise FetchError(f"cannot unpack {pin['file']}: {e}") from e
        site = stage / "site"
        if not site.is_dir():
            raise FetchError("the documentation package has no site folder")
        for p in list(site.iterdir()):
            if (stage / p.name).exists():
                raise FetchError(f"the documentation package has two {p.name!r}")
            p.rename(stage / p.name)
        site.rmdir()
        if not ((stage / "index.html").is_file() and (stage / "BUILD.json").is_file()
                and (stage / "LICENSES").is_dir()):
            raise FetchError("the documentation package is not complete")
        for root, dirs, names in os.walk(stage):
            os.chmod(root, 0o755)
            for n in names:
                os.chmod(os.path.join(root, n), 0o644)
        swap_in(stage, dest)
    except BaseException:
        shutil.rmtree(stage, ignore_errors=True)
        raise
    log(f"got {pin['file']} ({size} bytes); sha256 good; documentation {pin['commit'][:12]} served")


def remote_names(code):
    """The F-Droid file names of one version: the APK and the source tarball."""
    return (f"{PACKAGE}_{code}.apk", f"{PACKAGE}_{code}_src.tar.gz")


def wanted(args):
    """What this run must download: (code, name, the APK is new, the docs pin or None). The F-Droid
    API is asked only when the run includes the APK (not with --docs-only)."""
    code = name = None
    apk_new = False
    if not args.docs_only:
        code, name = newest_version(args.api, args.retry_wait)
        have = current(Path(args.dest))
        apk_new = not (have and have.get("versionCode") == code)
    pin = read_docs_pin(args.docs_pin) if args.docs_pin else None
    docs = pin if pin is not None and not docs_current(args.docs_dest, pin) else None
    return code, name, apk_new, docs


def plan_total(args, code, apk_new, docs):
    """K2GO-682: the bytes of the whole run; 0 (not known) when the size of one part is not known."""
    parts = []
    if apk_new:
        parts.append(plan_bytes(args.mirror, remote_names(code)))
    if docs is not None:
        parts.append(head_size(docs_url(docs)))
    return 0 if not parts or 0 in parts else sum(parts)


def size_only(args):
    """K2GO-682: print only the status marker of the job runners ('#status=uptodate', or
    '#status=stage bytes=N') and write nothing. The app asks for it before an update on mobile data."""
    code, _, apk_new, docs = wanted(args)
    if not apk_new and docs is None:
        print("#status=uptodate", flush=True)
    else:
        print(f"#status=stage bytes={plan_total(args, code, apk_new, docs)}", flush=True)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def current(dest):
    """The version.json of the served folder when all its files are there, else None."""
    try:
        info = json.loads((dest / "version.json").read_text(encoding="utf-8"))
        for entry in (info["apk"], info["source"]):
            if (dest / entry["file"]).stat().st_size != entry["size"]:
                return None
            if not (dest / (entry["file"] + ".asc")).is_file():
                return None
        return info
    except (OSError, ValueError, KeyError, TypeError):
        return None


def swap_in(stage, dest):
    """Replace dest with stage. nginx serves the old or the new folder, never a part of one."""
    old = dest.with_name(dest.name + ".old")
    shutil.rmtree(old, ignore_errors=True)
    if dest.exists():
        dest.rename(old)
    try:
        stage.rename(dest)
    except OSError:
        if old.exists():
            old.rename(dest)
        raise
    shutil.rmtree(old, ignore_errors=True)


def fetch(args):
    code, name, apk_new, docs = wanted(args)
    label = name or "documentation"
    if not apk_new and docs is None:
        log(f"result: up-to-date {label}")
        return
    if docs is not None:
        log(f"documentation: the box does not serve the pinned package {docs['commit'][:12]}")
    log(f"plan: bytes {plan_total(args, code, apk_new, docs)}")   # K2GO-682: the total
    steps = (2 if apk_new else 0) + (1 if docs is not None else 0)
    if apk_new:
        fetch_apk(args, code, name, steps)
    if docs is not None:
        install_docs(docs, args.docs_dest, args.retry_wait, (steps, steps))
    log(f"result: updated {label}")


def fetch_apk(args, code, name, steps):
    dest = Path(args.dest)
    have = current(dest)
    log(f"newest phyphox on F-Droid: {name} (code {code}); served: {have['version'] if have else 'none'}")
    apk_remote, src_remote = remote_names(code)

    stage = dest.with_name(dest.name + ".new")
    shutil.rmtree(stage, ignore_errors=True)
    stage.mkdir(parents=True)
    try:
        with tempfile.TemporaryDirectory() as work:
            verifier = Verifier(args.key, work)
            files = {}
            wanted = (("apk", apk_remote, f"phyphox-{name}.apk"),
                      ("source", src_remote, f"phyphox-{name}-src.tar.gz"))
            for step, (kind, remote, local) in enumerate(wanted, 1):
                got = download(remote, args.mirror, stage, verifier, args.retry_wait,
                               (step, steps))
                got.rename(stage / local)
                (stage / (remote + ".asc")).rename(stage / (local + ".asc"))
                files[kind] = {"file": local, "size": (stage / local).stat().st_size,
                               "sha256": sha256(stage / local)}
        info = {"package": PACKAGE, "version": name, "versionCode": code, "source": files["source"],
                "apk": files["apk"], "from": "F-Droid",
                "fetched": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}
        (stage / "version.json").write_text(json.dumps(info, indent=2) + "\n", encoding="utf-8")
        for p in [stage, *stage.iterdir()]:
            os.chmod(p, 0o755 if p.is_dir() else 0o644)
        swap_in(stage, dest)
    except BaseException:
        shutil.rmtree(stage, ignore_errors=True)
        raise
    log(f"phyphox {name} served")


def main(argv=None):
    ap = argparse.ArgumentParser(description="Get the newest phyphox from F-Droid.")
    ap.add_argument("--config", help="fdroid.json: the F-Droid API URL and the mirrors")
    ap.add_argument("--api", help="F-Droid API URL of the package (replaces the config value)")
    ap.add_argument("--mirror", action="append",
                    help="F-Droid repository URL; give several, in the order to try (replaces the "
                         "config list)")
    ap.add_argument("--key", help="armored F-Droid public key (not with --docs-only)")
    ap.add_argument("--dest", help="the served downloads folder (not with --docs-only)")
    ap.add_argument("--docs-pin", help="K2GO-682: docs.json, the pin of the documentation package")
    ap.add_argument("--docs-dest", help="K2GO-682: the served documentation folder")
    ap.add_argument("--docs-only", action="store_true",
                    help="K2GO-682: only the documentation; do not ask F-Droid")
    ap.add_argument("--retry-wait", type=int, default=240,
                    help="seconds to keep trying the mirrors for one file")
    ap.add_argument("--size-only", action="store_true",
                    help="K2GO-682: print the status marker with the download size; write nothing")
    args = ap.parse_args(argv)
    if bool(args.docs_pin) != bool(args.docs_dest):
        ap.error("give --docs-pin and --docs-dest together")
    if args.docs_only:
        if not args.docs_pin:
            ap.error("--docs-only needs --docs-pin and --docs-dest")
        return run_docs_only(args)
    if not args.key or not args.dest:
        ap.error("give --key and --dest")
    if args.config:
        try:
            config = json.loads(Path(args.config).read_text(encoding="utf-8"))
            args.api = args.api or config["api"]
            args.mirror = args.mirror or list(config["mirrors"])
        except (OSError, ValueError, KeyError, TypeError) as e:
            ap.error(f"cannot read the F-Droid sources from {args.config}: {e}")
    if not args.api or not args.mirror:
        ap.error("give --config, or --api and --mirror")
    if args.size_only:
        try:
            size_only(args)
        except (FetchError, *NET_ERRORS) as e:
            print(f"size not known: {e}", file=sys.stderr)
            return 1
        return 0
    try:
        fetch(args)
    except (FetchError, *NET_ERRORS) as e:
        # The served folder did not change. When it holds a complete version, the box still serves
        # phyphox: the caller warns and goes on. With no complete version, the caller fails.
        have = current(Path(args.dest))
        if have:
            log(f"result: kept {have.get('version')}: the update failed: {e}")
            return 3
        log(f"result: failed: {e}")
        return 1
    return 0


def run_docs_only(args):
    """The documentation alone. A failure keeps the served page (the package, or the placeholder
    page): exit 3, the same meaning as a failed APK update with a served version."""
    try:
        if args.size_only:
            size_only(args)
        else:
            fetch(args)
    except (FetchError, *NET_ERRORS) as e:
        if args.size_only:
            print(f"size not known: {e}", file=sys.stderr)
            return 1
        log(f"result: kept the served documentation: the update failed: {e}")
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
