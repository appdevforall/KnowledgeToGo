#!/usr/bin/env python3
# nginx_log_privacy.py: K2GO-626. The nginx access log of the box must not identify who used the
# server (K2GO-559). This reads the rendered nginx config of a rootfs tree (nginx.conf and each
# file that it includes) and fails when an access_log can write a variable that is not in
# ALLOWED_VARS.
#
# Usage: nginx_log_privacy.py --root <rootfs> [--conf /etc/nginx/nginx.conf]
# Exit 0: each access log is clean. Exit 1: one or more findings, one line each on stdout.
# Copyright (c) 2026 AppDevForAll.
import argparse
import fnmatch
import os
import re
import sys

# The one source of "what an access log can record". A variable that is not here fails the bake:
# also a new request header, or a variable made from the client address (map, set). Add a variable
# only when it cannot identify the user. Today: the K2GO-559 "awstats" format and the IIAB
# "scripts" format.
ALLOWED_VARS = frozenset({
    "remote_user", "time_local", "request", "status", "body_bytes_sent", "http_referer",
    "document_root", "fastcgi_script_name", "fastcgi_path_info",
})

# nginx predefines "combined" (ngx_http_log_module). An access_log with no format uses it, and an
# http block with no access_log writes logs/access.log with it.
COMBINED = ('$remote_addr - $remote_user [$time_local] "$request" $status $body_bytes_sent '
            '"$http_referer" "$http_user_agent"')

VAR_RE = re.compile(r"\$(?:\{(\w+)\}|(\w+))")
MAX_INCLUDE_DEPTH = 20


class ConfError(Exception):
    pass


def variables(text):
    return {a or b for a, b in VAR_RE.findall(text)}


def tokenize(text, where):
    """nginx config tokens: (kind, value, line). kind is 'word', ';', '{' or '}'."""
    i, n, line = 0, len(text), 1
    while i < n:
        c = text[i]
        if c == "\n":
            line += 1
            i += 1
        elif c.isspace():
            i += 1
        elif c == "#":
            while i < n and text[i] != "\n":
                i += 1
        elif c in ";{}":
            yield c, c, line
            i += 1
        elif c in "\"'":
            start_line, i, buf = line, i + 1, []
            while i < n and text[i] != c:
                if text[i] == "\\" and i + 1 < n:
                    i += 1
                if text[i] == "\n":
                    line += 1
                buf.append(text[i])
                i += 1
            if i >= n:
                raise ConfError("%s:%d: quote not closed" % (where, start_line))
            i += 1
            yield "word", "".join(buf), start_line
        else:
            buf = []
            while i < n and not text[i].isspace() and text[i] not in ";":
                # "${name}" is one word; any other brace ends the word.
                if text[i] == "{" and buf and buf[-1] == "$":
                    end = text.find("}", i)
                    if end < 0:
                        raise ConfError("%s:%d: variable not closed" % (where, line))
                    buf.append(text[i:end + 1])
                    i = end + 1
                    continue
                if text[i] in "{}":
                    break
                if text[i] == "\\" and i + 1 < n:
                    i += 1
                buf.append(text[i])
                i += 1
            yield "word", "".join(buf), line


def parse(text, where):
    """A list of directives: dict(name, args, block, where). block is None or a list."""
    root = []
    stack = [root]
    words, first_line = [], 0
    for kind, value, line in tokenize(text, where):
        if kind == "word":
            if not words:
                first_line = line
            words.append(value)
        elif kind == ";":
            if words:
                stack[-1].append({"name": words[0], "args": words[1:], "block": None,
                                  "where": "%s:%d" % (where, first_line)})
            words = []
        elif kind == "{":
            if not words:
                raise ConfError("%s:%d: block with no name" % (where, line))
            block = []
            stack[-1].append({"name": words[0], "args": words[1:], "block": block,
                              "where": "%s:%d" % (where, first_line)})
            stack.append(block)
            words = []
        else:
            if len(stack) == 1:
                raise ConfError("%s:%d: unexpected }" % (where, line))
            stack.pop()
    if words or len(stack) != 1:
        raise ConfError("%s: unexpected end of file" % where)
    return root


def in_root(root, guest_path):
    """Host path of an absolute guest path. Symlinks resolve inside root, as in the box."""
    todo = [p for p in guest_path.split("/") if p]
    done, hops = [], 0
    while todo:
        part = todo.pop(0)
        if part == ".":
            continue
        if part == "..":
            if done:
                done.pop()
            continue
        host = os.path.join(root, *done, part)
        if os.path.islink(host):
            hops += 1
            if hops > 40:
                raise ConfError("symlink loop at /" + "/".join(done + [part]))
            target = os.readlink(host)
            if target.startswith("/"):
                done = []
            todo = [p for p in target.split("/") if p] + todo
            continue
        done.append(part)
    return os.path.join(root, *done)


class Checker:
    def __init__(self, root, conf):
        self.root = root
        self.prefix = os.path.dirname(conf)
        self.conf = conf
        self.findings = []
        self.formats = {}      # (top block, name) -> (vars, where)
        self.logs = []         # (top block, args, where)
        self.http_logs = 0     # access_log directives directly in the http block

    def load(self, guest_path, depth):
        if depth > MAX_INCLUDE_DEPTH:
            raise ConfError("includes nest deeper than %d at %s" % (MAX_INCLUDE_DEPTH, guest_path))
        host = in_root(self.root, guest_path)
        try:
            with open(host, encoding="utf-8", errors="replace") as handle:
                text = handle.read()
        except OSError as err:
            raise ConfError("cannot read %s (%s)" % (guest_path, err.strerror))
        return self.expand(parse(text, guest_path), depth)

    def include(self, pattern, where, depth):
        if not pattern.startswith("/"):
            pattern = self.prefix + "/" + pattern
        folder, base = pattern.rsplit("/", 1)
        if any(c in folder for c in "*?["):
            raise ConfError("%s: include with a wildcard in the folder: %s" % (where, pattern))
        if not any(c in base for c in "*?["):
            return self.load(pattern, depth + 1)
        host_dir = in_root(self.root, folder or "/")
        try:
            names = sorted(os.listdir(host_dir))
        except OSError:
            return []
        out = []
        for name in names:
            if name.startswith(".") and not base.startswith("."):
                continue   # glob(3), which nginx uses, skips hidden files
            if fnmatch.fnmatchcase(name, base) and os.path.isfile(in_root(self.root, folder + "/" + name)):
                out.extend(self.load(folder + "/" + name, depth + 1))
        return out

    def expand(self, directives, depth):
        """Put the content of each include in place, as nginx does."""
        out = []
        for d in directives:
            if d["name"] == "include" and d["block"] is None:
                if len(d["args"]) != 1:
                    raise ConfError("%s: include needs one argument" % d["where"])
                out.extend(self.include(d["args"][0], d["where"], depth))
            else:
                if d["block"] is not None:
                    d["block"] = self.expand(d["block"], depth)
                out.append(d)
        return out

    def collect(self, directives, top, in_http):
        for d in directives:
            if d["name"] == "log_format":
                if not d["args"]:
                    raise ConfError("%s: log_format with no name" % d["where"])
                parts = [a for a in d["args"][1:] if not a.startswith("escape=")]
                self.formats[(top, d["args"][0])] = (variables("".join(parts)), d["where"])
            elif d["name"] == "access_log":
                self.logs.append((top, d["args"], d["where"]))
                if in_http:
                    self.http_logs += 1
            if d["block"] is not None:
                block_top = top or d["name"]
                self.collect(d["block"], block_top, top is None and d["name"] == "http")

    def check_log(self, top, args, where):
        if not args:
            self.findings.append("%s: access_log with no argument" % where)
            return 0
        if args[0] == "off":
            return 0
        bad = variables(args[0]) - ALLOWED_VARS
        if bad:
            self.findings.append("%s: access_log path %s has the variable(s) %s"
                                 % (where, args[0], fmt(bad)))
        # The format is the second argument; buffer=, gzip, flush= and if= are parameters.
        name = "combined"
        if len(args) > 1 and args[1] != "gzip" and "=" not in args[1]:
            name = args[1]
        if name == "combined":
            used = variables(COMBINED)
        elif (top, name) in self.formats:
            used = self.formats[(top, name)][0]
        else:
            self.findings.append("%s: access_log %s uses the format %s, which is not defined"
                                 % (where, args[0], name))
            return 1
        bad = used - ALLOWED_VARS
        if bad:
            self.findings.append("%s: access_log %s uses the format %s with %s"
                                 % (where, args[0], name, fmt(bad)))
        return 1

    def run(self):
        try:
            tree = self.load(self.conf, 0)
            self.collect(tree, None, False)
        except ConfError as err:
            self.findings.append(str(err))
            return 0
        checked = sum(self.check_log(*log) for log in self.logs)
        if any(d["name"] == "http" and d["block"] is not None for d in tree) and self.http_logs == 0:
            self.findings.append("%s: the http block has no access_log, so nginx logs with the "
                                 "format combined" % self.conf)
        return checked


def fmt(names):
    return " ".join("$" + n for n in sorted(names))


def main(argv=None):
    ap = argparse.ArgumentParser(description="Fail when the nginx access log can identify a user.")
    ap.add_argument("--root", required=True, help="the rootfs tree (installed-rootfs/iiab)")
    ap.add_argument("--conf", default="/etc/nginx/nginx.conf", help="guest path of nginx.conf")
    opts = ap.parse_args(argv)
    checker = Checker(opts.root, opts.conf)
    checked = checker.run()
    if checker.findings:
        for line in checker.findings:
            print("FAIL " + line)
        return 1
    print("%d access_log directive(s) write only allowed variables" % checked)
    return 0


if __name__ == "__main__":
    sys.exit(main())
