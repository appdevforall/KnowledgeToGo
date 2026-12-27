#!/usr/bin/env python3
"""make-page.py <published page or - when there is none> <folder of new wheels> <new page>

Write the one page that pip reads (find-links). A published wheel never changes: its line stays, and a
new file with the same name is not used. Prints the names of the wheels to upload, one on each line."""
import hashlib
import html
import os
import re
import sys

LINE = re.compile(r'<a href="([^"#]+\.whl)#sha256=([0-9a-f]{64})">')


def read_page(text):
    return dict(LINE.findall(text))


def new_wheels(published, folder):
    names = sorted(f for f in os.listdir(folder) if f.endswith(".whl"))
    return {f: hashlib.sha256(open(os.path.join(folder, f), "rb").read()).hexdigest()
            for f in names if f not in published}


def write_page(wheels):
    rows = "".join('<a href="%s#sha256=%s">%s</a><br>\n' % (html.escape(f), h, html.escape(f))
                   for f, h in sorted(wheels.items()))
    return ('<!DOCTYPE html>\n<html><head><meta charset="utf-8"><title>Knowledge to Go: pip wheels</title></head>'
            '<body>\n' + rows + '</body></html>\n')


def main(old, folder, out):
    published = {}
    if old != "-":
        published = read_page(open(old, encoding="utf-8").read())
        if not published:
            sys.exit("the published page has no wheel: stop, so that no line is lost")
    new = new_wheels(published, folder)
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write(write_page({**published, **new}))
    print("\n".join(new), end="\n" if new else "")


if __name__ == "__main__":
    main(*sys.argv[1:])
