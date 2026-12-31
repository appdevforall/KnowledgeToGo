#!/usr/bin/env python3
"""Build the offline copy of the phyphox technical documentation (K2GO-668).

The box serves this copy at /phyphox/docs/. It is the upstream MkDocs site, built as is at one
pinned commit: no page is changed or added. The pin is the "docs" entry of
tools/upstream-patches/overlays/roles/phyphox/files/docs.json (one source for the build and the
role).

Steps:
  1. Get the upstream repository at the pinned commit (git checks the commit hash).
  2. Install the pinned requirements of that commit in a new virtual environment.
  3. Run "mkdocs build --strict", as upstream does. The build reads the whole repository for its
     checks; the site holds only the documentation pages and their assets.
  4. Pack the site and the license texts into one tar.gz with fixed names, order and times, so two
     builds of the same pin give the same bytes. Print its sha256.

Run it on Linux (the CI job). Upstream checks a test fixture byte for byte, and a Python with the
zlib-ng library (for example the Windows build) compresses it differently, so that check fails.

Usage: build_docs.py --out DIR [--src DIR]
  --src  use this checkout of the pinned commit instead of a new clone (for a local trial).
"""

import argparse
import gzip
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import venv

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PIN_FILE = os.path.join(ROOT, "tools", "upstream-patches", "overlays", "roles", "phyphox",
                        "files", "docs.json")
# The license of the theme. The site ships its compiled scripts and styles, so its MIT notice
# goes with the copy.
THEME_DIST = "mkdocs_material"
FIXED_TIME = 0


def run(cmd, cwd=None):
    print("+ " + " ".join(cmd), flush=True)
    subprocess.run(cmd, cwd=cwd, check=True)


def fetch(repo, commit, dest):
    run(["git", "init", "-q", dest])
    run(["git", "-C", dest, "fetch", "-q", "--depth", "1", repo, commit])
    run(["git", "-C", dest, "checkout", "-q", "--detach", "FETCH_HEAD"])
    head = subprocess.run(["git", "-C", dest, "rev-parse", "HEAD"], check=True,
                          capture_output=True, text=True).stdout.strip()
    if head != commit:
        sys.exit("checkout is %s, the pin is %s" % (head, commit))


def env_python(env_dir):
    sub = "Scripts" if os.name == "nt" else "bin"
    return os.path.join(env_dir, sub, "python.exe" if os.name == "nt" else "python")


def theme_license(py):
    code = ("import importlib.metadata as m, sys; d = m.distribution(sys.argv[1]); "
            "f = [p for p in d.files if p.name in ('LICENSE', 'LICENSE.md', 'LICENSE.txt')]; "
            "print(d.locate_file(f[0]) if f else '')")
    path = subprocess.run([py, "-c", code, THEME_DIST], check=True, capture_output=True,
                          text=True).stdout.strip()
    if not path or not os.path.isfile(path):
        sys.exit("no license file in the %s package" % THEME_DIST)
    return path


def add_file(tar, arcname, data):
    info = tarfile.TarInfo(arcname)
    info.size = len(data)
    info.mtime = FIXED_TIME
    info.mode = 0o644
    info.uid = info.gid = 0
    info.uname = info.gname = ""
    tar.addfile(info, io.BytesIO(data))


def pack(site, licenses, build_info, out_path):
    """A tar.gz with sorted members, fixed times and owners, and no gzip name or time."""
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.PAX_FORMAT) as tar:
        add_file(tar, "BUILD.json", (json.dumps(build_info, indent=2, sort_keys=True)
                                     + "\n").encode())
        for name, path in sorted(licenses.items()):
            with open(path, "rb") as f:
                add_file(tar, "LICENSES/" + name, f.read())
        files = []
        for base, dirs, names in os.walk(site):
            dirs.sort()
            for n in names:
                full = os.path.join(base, n)
                files.append(os.path.relpath(full, site).replace(os.sep, "/"))
        for rel in sorted(files):
            with open(os.path.join(site, rel), "rb") as f:
                add_file(tar, "site/" + rel, f.read())
    with open(out_path, "wb") as f:
        with gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=FIXED_TIME,
                           compresslevel=9) as gz:
            gz.write(raw.getvalue())
    h = hashlib.sha256()
    with open(out_path, "rb") as f:
        h.update(f.read())
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--src")
    args = ap.parse_args()

    with open(PIN_FILE, encoding="utf-8") as f:
        pin = json.load(f)["docs"]
    repo, commit = pin["repo"], pin["commit"]
    os.makedirs(args.out, exist_ok=True)

    with tempfile.TemporaryDirectory() as work:
        src = args.src or os.path.join(work, "src")
        if not args.src:
            fetch(repo, commit, src)
        env_dir = os.path.join(work, "venv")
        venv.create(env_dir, with_pip=True)
        py = env_python(env_dir)
        run([py, "-m", "pip", "install", "-q", "--disable-pip-version-check",
             "-r", os.path.join(src, "requirements.txt")])
        site = os.path.join(work, "site")
        run([py, "-m", "mkdocs", "build", "--strict", "-d", site], cwd=src)

        freeze = subprocess.run([py, "-m", "pip", "freeze", "--all"], check=True,
                                capture_output=True, text=True).stdout.split()
        build_info = {"repo": repo, "commit": commit, "build": "mkdocs build --strict",
                      "packages": sorted(freeze)}
        licenses = {
            "phyphox-docs-CC-BY-4.0.txt": os.path.join(src, "LICENSE-CC-BY-4.0"),
            "phyphox-docs-GPL-3.0.txt": os.path.join(src, "LICENSE"),
            "mkdocs-material-MIT.txt": theme_license(py),
        }
        name = pin["file"]
        out_path = os.path.join(args.out, name)
        digest = pack(site, licenses, build_info, out_path)
    print("%s  %s" % (digest, name))
    print("size %d" % os.path.getsize(out_path))


if __name__ == "__main__":
    main()
