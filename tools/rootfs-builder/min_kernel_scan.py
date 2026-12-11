#!/usr/bin/env python3
# min_kernel_scan.py: K2GO-613. Reads the minimum kernel that each ARM ELF file of a tree needs, and
# fails when a file needs a newer kernel than the minimum supported kernel (min-kernel.txt), unless
# an allow line of min-kernel.txt accepts it. It reads only the ELF headers; it runs nothing.
#
# Where the value comes from:
#   - glibc (static or dynamic, also libc.so.6): the GNU ABI tag note ("for GNU/Linux x.y.z").
#     glibc refuses to start on an older kernel ("FATAL: kernel too old").
#   - Go: the Go version in .go.buildinfo (GO_MIN_KERNEL).
#   - bionic (Android note): no kernel value. The kernel matrix (K2GO-595) tests these files.
#
# Usage: min_kernel_scan.py --root <dir> [--config <file>] [--summary <file>] [--title <text>]
# Exit 0: no finding. Exit 1: one or more files need a newer kernel. Exit 2: usage or config error.
# Copyright (c) 2026 AppDevForAll.
import argparse
import fnmatch
import os
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_CONFIG = os.path.join(HERE, "min-kernel.txt")

EM_ARM = 40
EM_AARCH64 = 183
ABI_OF_MACHINE = {EM_ARM: "armeabi-v7a", EM_AARCH64: "arm64-v8a"}
ET_EXEC = 2
PT_DYNAMIC = 2
PT_INTERP = 3
PT_NOTE = 4
DT_FLAGS_1 = 0x6FFFFFFB
DF_1_PIE = 0x08000000
NT_GNU_ABI_TAG = 1
NT_ANDROID_IDENT = 1
GO_MAGIC = b"\xff Go buildinf:"
UNREAD_LIST = 20    # the summary lists at most this many files that the scan could not read

# Go release notes: Go 1.24 and later need Linux 3.2; Go 1.18 to 1.23 need 2.6.32. A Go file
# whose version cannot be read gets the newest floor.
GO_MIN_KERNEL = [((1, 24), (3, 2, 0)), ((0, 0), (2, 6, 32))]


class ConfigError(Exception):
    pass


def parse_version(text):
    parts = text.split(".")
    if not 1 <= len(parts) <= 3 or not all(p.isdigit() for p in parts):
        raise ValueError("not a kernel version: %r" % text)
    return tuple(int(p) for p in parts) + (0,) * (3 - len(parts))


def fmt_version(v):
    return "%d.%d.%d" % v


def read_config(path):
    """(minimum, [(abi, glob, kernel, reason)]) from min-kernel.txt."""
    minimum, allow = None, []
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            words = line.split()
            if not words or words[0].startswith("#"):
                continue    # only a full line is a comment, so a reason can contain '#'
            try:
                if words[0] == "minimum" and len(words) == 2:
                    if minimum is not None:
                        raise ValueError("a second 'minimum' line")
                    minimum = parse_version(words[1])
                elif words[0] == "allow" and len(words) >= 5:
                    if words[1] not in ABI_OF_MACHINE.values():
                        raise ValueError("unknown ABI %r" % words[1])
                    allow.append((words[1], words[2], parse_version(words[3]), " ".join(words[4:])))
                else:
                    raise ValueError("expected 'minimum <kernel>' or 'allow <abi> <glob> <kernel> <reason>'")
            except ValueError as e:
                raise ConfigError("%s:%d: %s" % (path, n, e))
    if minimum is None:
        raise ConfigError("%s: no 'minimum <kernel>' line" % path)
    return minimum, allow


def go_version(f, shdrs, end):
    """(major, minor) from the .go.buildinfo section (Go 1.18 format), None if not readable."""
    off = shdrs.get(".go.buildinfo")
    if off is None:
        return None
    f.seek(off)
    head = f.read(64)
    if not head.startswith(GO_MAGIC) or len(head) < 33 or not head[15] & 2:
        return None
    # Varint length, then the version string ("go1.26.1").
    size, shift, i = 0, 0, 32
    while i < len(head):
        b = head[i]
        size |= (b & 0x7F) << shift
        i += 1
        if not b & 0x80:
            break
        shift += 7
    f.seek(off + i)
    text = f.read(min(size, 64)).decode("ascii", "replace")
    if not text.startswith("go"):
        return None
    try:
        return parse_version(text[2:].split("-")[0].split(" ")[0])[:2]
    except ValueError:
        return None


def scan_elf(path):
    """None for a file that is not an ARM ELF file, else a dict: abi, link, kind, need.
    link: dynamic (a program with an interpreter), static (a program without one: ET_EXEC, or a
    static PIE with DF_1_PIE) or library."""
    with open(path, "rb") as f:
        ident = f.read(64)
        if len(ident) < 52 or ident[:4] != b"\x7fELF" or ident[4] not in (1, 2) \
                or ident[5] not in (1, 2):
            return None
        is64 = ident[4] == 2
        end = "<" if ident[5] == 1 else ">"
        e_type, machine = struct.unpack_from(end + "HH", ident, 16)
        if machine not in ABI_OF_MACHINE:
            return None
        if is64:
            phoff, shoff = struct.unpack_from(end + "QQ", ident, 32)
            phentsize, phnum, shentsize, shnum, shstrndx = struct.unpack_from(end + "HHHHH", ident, 54)
        else:
            phoff, shoff = struct.unpack_from(end + "II", ident, 28)
            phentsize, phnum, shentsize, shnum, shstrndx = struct.unpack_from(end + "HHHHH", ident, 42)

        interp, abi_tag, android, pie = False, None, False, False
        f.seek(phoff)
        phdrs = f.read(phentsize * phnum)
        for i in range(phnum if len(phdrs) == phentsize * phnum else 0):
            if is64:
                p_type, _, p_offset, _, _, p_filesz, _, p_align = struct.unpack_from(
                    end + "IIQQQQQQ", phdrs, i * phentsize)
            else:
                p_type, p_offset, _, _, p_filesz, _, _, p_align = struct.unpack_from(
                    end + "IIIIIIII", phdrs, i * phentsize)
            if p_type == PT_INTERP:
                interp = True
            elif p_type == PT_DYNAMIC and 0 < p_filesz <= 1 << 16:
                f.seek(p_offset)
                dyn = f.read(p_filesz)
                fmt, size = (end + "qQ", 16) if is64 else (end + "iI", 8)
                for k in range(0, len(dyn) - size + 1, size):
                    tag, val = struct.unpack_from(fmt, dyn, k)
                    if tag == 0:
                        break
                    if tag == DT_FLAGS_1 and val & DF_1_PIE:
                        pie = True
            elif p_type == PT_NOTE and 0 < p_filesz <= 1 << 16:
                f.seek(p_offset)
                seg = f.read(p_filesz)
                align = 8 if p_align == 8 else 4
                j = 0
                while j + 12 <= len(seg):
                    namesz, descsz, ntype = struct.unpack_from(end + "III", seg, j)
                    name = seg[j + 12:j + 12 + namesz].rstrip(b"\0")
                    d0 = j + 12 + ((namesz + align - 1) & ~(align - 1))
                    desc = seg[d0:d0 + descsz]
                    if name == b"GNU" and ntype == NT_GNU_ABI_TAG and len(desc) >= 16:
                        os_id, a, b, c = struct.unpack_from(end + "IIII", desc)
                        if os_id == 0:
                            abi_tag = (a, b, c)
                    elif name == b"Android" and ntype == NT_ANDROID_IDENT:
                        android = True
                    j = d0 + ((descsz + align - 1) & ~(align - 1))

        # Section names, only to find .go.buildinfo.
        shdrs = {}
        if 0 < shnum <= 4096 and shstrndx < shnum and shentsize >= (64 if is64 else 40):
            f.seek(shoff)
            table = f.read(shentsize * shnum)
            if len(table) == shentsize * shnum:
                def sec(k):
                    if is64:
                        name, _, _, _, off, size = struct.unpack_from(end + "IIQQQQ", table, k * shentsize)
                    else:
                        name, _, _, _, off, size = struct.unpack_from(end + "IIIIII", table, k * shentsize)
                    return name, off, size
                _, stroff, strsize = sec(shstrndx)
                f.seek(stroff)
                strtab = f.read(min(strsize, 1 << 16))
                for k in range(shnum):
                    name, off, _ = sec(k)
                    if strtab[name:name + 14] == b".go.buildinfo\0":
                        shdrs[".go.buildinfo"] = off
        go = go_version(f, shdrs, end) if shdrs else None
        is_go = ".go.buildinfo" in shdrs

    link = "dynamic" if interp else "static" if e_type == ET_EXEC or pie else "library"
    need = abi_tag
    if is_go:
        go_need = next(k for v, k in GO_MIN_KERNEL if (go or (99, 0)) >= v)
        need = max(need or go_need, go_need)
        kind = "Go %s" % ("%d.%d" % go if go else "(version not read)")
    elif abi_tag:
        kind = "glibc"
    elif android:
        kind = "bionic"
    else:
        kind = "no note"
    return {"abi": ABI_OF_MACHINE[machine], "link": link, "kind": kind, "need": need}


def walk(root):
    """Yield (path from root with a leading /, real path) of each regular file. No symlinks."""
    stack = [root]
    while stack:
        d = stack.pop()
        try:
            entries = list(os.scandir(d))
        except OSError:
            continue
        for e in entries:
            if e.is_dir(follow_symlinks=False):
                stack.append(e.path)
            elif e.is_file(follow_symlinks=False):
                yield "/" + os.path.relpath(e.path, root).replace(os.sep, "/"), e.path


def allowed(rel, info, allow):
    for abi, glob, kernel, reason in allow:
        if abi == info["abi"] and fnmatch.fnmatchcase(rel, glob) and info["need"] <= kernel:
            return reason
    return None


def is_elf(path):
    try:
        with open(path, "rb") as f:
            return f.read(4) == b"\x7fELF"
    except OSError:
        return False


def scan(root, minimum, allow):
    """(groups, rows, unread): groups[(abi, link, kind, need)] = [count, example]; rows for files
    above the minimum: (abi, rel, need, reason or None); unread: files that the scan could not read
    (an ARM ELF file with a bad header, or a file with no read permission). They do not fail:
    the summary lists them."""
    groups, rows, unread = {}, [], []
    for rel, path in walk(root):
        try:
            info = scan_elf(path)
        except (OSError, struct.error):
            if is_elf(path) or not os.access(path, os.R_OK):
                unread.append(rel)
            continue
        if info is None:
            continue
        key = (info["abi"], info["link"], info["kind"], info["need"])
        g = groups.setdefault(key, [0, rel])
        g[0] += 1
        if info["need"] and info["need"] > minimum:
            rows.append((info["abi"], rel, info["need"], allowed(rel, info, allow)))
    return groups, sorted(rows), sorted(unread)


def cell(path):
    """A path in a code span of a Markdown table cell: a '|' or a backtick cannot break the row."""
    return "`%s`" % path.replace("`", "'").replace("|", "\\|")


def need_text(link, kind, need):
    if need:
        return fmt_version(need)
    if kind == "bionic":
        return "kernel matrix only" if link == "static" else "phone libc"
    return "not known"


def report(title, root, minimum, groups, rows, unread=()):
    """The Markdown table for the job summary."""
    fails = sum(1 for r in rows if r[3] is None)
    if fails:
        verdict = "**%d file(s) need a newer kernel and no allow line accepts them.**" % fails
    elif rows:
        verdict = "%d file(s) need a newer kernel; an allow line accepts each one (known risk, see below)." % len(rows)
    else:
        verdict = "No file needs a newer kernel."
    no_note = sum(c for (_, link, kind, _), (c, _) in groups.items() if link == "static" and kind == "no note")
    if no_note:
        verdict += " %d static file(s) have no kernel note: the scan cannot check them." % no_note
    if unread:
        verdict += " %d file(s) could not be read: the scan did not check them (see below)." % len(unread)
    out = ["### %s" % title, "",
           "Minimum supported kernel: %s (`tools/rootfs-builder/min-kernel.txt`). Tree: `%s`. %s"
           % (fmt_version(minimum), root, verdict),
           "", "| ABI | Link | Kind | Needs kernel | Files | Example |", "|---|---|---|---|---|---|"]
    for (abi, link, kind, need), (count, example) in sorted(
            groups.items(), key=lambda kv: (kv[0][0], kv[0][3] or (0, 0, 0), kv[0][1], kv[0][2])):
        out.append("| %s | %s | %s | %s | %d | %s |" % (abi, link, kind, need_text(link, kind, need),
                                                         count, cell(example)))
    if rows:
        out += ["", "| ABI | File above the minimum | Needs kernel | Result |", "|---|---|---|---|"]
        for abi, rel, need, reason in rows:
            out.append("| %s | %s | %s | %s |" % (abi, cell(rel), fmt_version(need),
                                                   "accepted: " + reason if reason else "**FAIL**"))
    if unread:
        out += ["", "| File that the scan could not read (bad ELF header or no read permission) |", "|---|"]
        out += ["| %s |" % cell(rel) for rel in unread[:UNREAD_LIST]]
        if len(unread) > UNREAD_LIST:
            out.append("| ... and %d more |" % (len(unread) - UNREAD_LIST))
    return "\n".join(out) + "\n"


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--root", required=True, help="the tree to scan (a rootfs, or a jniLibs folder)")
    ap.add_argument("--config", default=DEFAULT_CONFIG)
    ap.add_argument("--summary", help="append the Markdown table to this file")
    ap.add_argument("--title", default="Minimum kernel of each binary (K2GO-613)")
    args = ap.parse_args(argv)
    if not os.path.isdir(args.root):
        print("ERROR: not a folder: %s" % args.root, file=sys.stderr)
        return 2
    try:
        minimum, allow = read_config(args.config)
    except (OSError, ConfigError) as e:
        print("ERROR: %s" % e, file=sys.stderr)
        return 2
    groups, rows, unread = scan(args.root, minimum, allow)
    text = report(args.title, args.root, minimum, groups, rows, unread)
    # A file name that is not UTF-8 comes back from os.scandir with surrogates.
    sys.stdout.write(text.encode("utf-8", "backslashreplace").decode("utf-8"))
    if args.summary:
        with open(args.summary, "a", encoding="utf-8", errors="backslashreplace") as f:
            f.write(text)
    if not groups:
        print("ERROR: no ARM ELF file in %s" % args.root, file=sys.stderr)
        return 2
    return 1 if any(r[3] is None for r in rows) else 0


if __name__ == "__main__":
    sys.exit(main())
