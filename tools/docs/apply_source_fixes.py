#!/usr/bin/env python3
# =============================================================================
# Name        : apply_source_fixes.py  (K2GO-689)
# Author      : AppDevForAll
# Copyright   : Copyright (c) 2026 AppDevForAll
# Description : Apply the text corrections of static/k2go-docs/source-fixes.json to an unpacked
#               Help+Manual export, before the English manual is committed and translated.
#
# The docs team owns the export (a zip). A wrong text in it (for example the project name "Code on
# the Go" in the K2Go manual header) must not wait for a new zip, and it must not be translated
# into every language. Each fix is one exact text replacement: the files it applies to, the text
# to find, the new text, and why. tools/docs/build-help-docs.sh runs this script after it unzips a
# new export, so the fixes stay applied on every new zip.
#
# A fix that finds nothing is stale: the docs team corrected the source, or the text changed. The
# script says so; remove the fix from the list (or update it) and tell the docs team.
#
# Usage: apply_source_fixes.py <export_dir> [<fixes.json>]
# =============================================================================
import fnmatch
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_FIXES = os.path.join(os.path.dirname(os.path.dirname(HERE)), "static", "k2go-docs",
                             "source-fixes.json")


def main():
    if len(sys.argv) < 2:
        sys.exit("usage: apply_source_fixes.py <export_dir> [<fixes.json>]")
    root = sys.argv[1]
    fixes_path = sys.argv[2] if len(sys.argv) > 2 else DEFAULT_FIXES
    fixes = json.load(open(fixes_path, encoding="utf-8"))["fixes"]
    files = []
    for d, _, names in os.walk(root):
        for n in names:
            files.append(os.path.relpath(os.path.join(d, n), root).replace("\\", "/"))
    stale = 0
    for fix in fixes:
        count = 0
        for rel in sorted(files):
            if not any(fnmatch.fnmatch(rel, g) for g in fix["files"]):
                continue
            path = os.path.join(root, rel)
            data = open(path, "rb").read()
            find = fix["find"].encode("utf-8")
            n = data.count(find)
            if n:
                open(path, "wb").write(data.replace(find, fix["replace"].encode("utf-8")))
                count += n
        if count == 0:
            stale += 1
            print("[source-fixes] STALE (found nothing): %s" % fix["why"], file=sys.stderr)
        else:
            print("[source-fixes] %d x %s" % (count, fix["why"]), file=sys.stderr)
    if stale:
        print("[source-fixes] %d stale fix(es): update static/k2go-docs/source-fixes.json"
              % stale, file=sys.stderr)


if __name__ == "__main__":
    main()
