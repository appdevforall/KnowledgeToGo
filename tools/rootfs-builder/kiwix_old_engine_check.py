#!/usr/bin/env python3
# kiwix_old_engine_check.py: K2GO-659. The scripts of the Kiwix pages must not need the newer parts of
# import.meta. kiwix-tools 3.8 called import.meta.resolve(), which Chrome has only since 105: the
# Wikipedia page showed no books, and the HTTP answers were all 200. dash-node-nginx.conf rewrites it.
#
# This check reads the pages as a browser gets them, follows their scripts, and fails when a script
# uses any part of import.meta other than import.meta.url. It is the one source of the rule for two
# callers: tests/kiwix/old-engine (before the bake) and smoke-rootfs.sh (the finished image). It does
# not look for other new syntax: only a real old browser shows that.
#
# Usage: kiwix_old_engine_check.py --base http://127.0.0.1:8085
# Prints one OK or FAIL line. Exit 0: pass. Exit 1: fail.
import argparse
import http.client
import re
import sys
import urllib.request
from html import unescape
from urllib.parse import parse_qs, urljoin, urlsplit

PAGES = ("/kiwix/", "/kiwix/viewer")
SCRIPT_SRC = re.compile(r"""<script\b[^>]*?\bsrc=["']([^"']+)["']""", re.I)
STATIC_IMPORT = re.compile(r"""\b(?:from|import)\s*["'](\.{1,2}/[^"']+)["']""")
NEW_META = re.compile(r"\bimport\.meta\b(?!\.url\b).{0,20}")
# The script that nginx rewrites. Browsers keep the old copy for a year, so it needs its new address.
REWRITTEN = "/kiwix/skin/i18n.js"


def get(url):
    try:
        with urllib.request.urlopen(url, timeout=20) as answer:
            return answer.read().decode("utf-8", "replace")
    except (OSError, http.client.HTTPException) as error:
        raise RuntimeError("cannot read %s: %s" % (url, error)) from error


def problems(base):
    found, seen, queue = [], set(), []
    for page in PAGES:
        sources = [unescape(src) for src in SCRIPT_SRC.findall(get(base + page))]
        if not sources:
            found.append("%s names no script: the page changed, and so must this check" % page)
        for src in sources:
            url = urljoin(base + page, src)
            parts = urlsplit(url)
            if parts.path == REWRITTEN and "k2go" not in parse_qs(parts.query):
                found.append("%s loads %s at its old address" % (page, REWRITTEN))
            queue.append(url)
    while queue:
        url = queue.pop()
        if url in seen:
            continue
        seen.add(url)
        code = get(url)
        for use in NEW_META.findall(code):
            found.append("%s uses %s" % (urlsplit(url).path, use.strip()))
        queue += [urljoin(url, ref) for ref in STATIC_IMPORT.findall(code)]
    return found, len(seen)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", required=True)
    base = parser.parse_args().base.rstrip("/")
    try:
        found, count = problems(base)
    except RuntimeError as error:
        found, count = [str(error)], 0
    if found:
        print("FAIL the Kiwix pages in an old browser engine: " + "; ".join(found))
        return 1
    print("OK the Kiwix pages need no new part of import.meta (%d scripts read)" % count)
    return 0


if __name__ == "__main__":
    sys.exit(main())
