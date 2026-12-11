#!/usr/bin/env python3
# =============================================================================
# gen-app-filters.py: write app-filters.txt, the syscalls that the Android 8 to 10 app filter
# allows (K2GO-595).
# Author    : AppDevForAll
# Copyright : Copyright (c) 2026 AppDevForAll
#
# Android 8.0 to 10 put a seccomp filter on each app process (bionic seccomp_policy.cpp). The box
# and PRoot inherit it. A syscall that is not on its list gets SIGSYS. Android 11 and later do not
# trap the syscalls that the box uses. probe.c (app-filter) installs the filter from this list.
#
# The input is the bionic libc folder of each release (AOSP tag android-<v>_r1). This script only
# reads the files; it does not run AOSP code.
#   8.0, 8.1, 9: libc/seccomp/<arch>_policy.cpp (9: <arch>_app_policy.cpp), the BPF that AOSP
#                generated and committed. The script runs that BPF on each syscall number.
#   10:          the policy is generated in the build, so the script makes it as genseccomp.py
#                does: SYSCALLS.TXT + SECCOMP_WHITELIST_COMMON.TXT + SECCOMP_WHITELIST_APP.TXT,
#                minus SECCOMP_BLACKLIST_COMMON.TXT and SECCOMP_BLACKLIST_APP.TXT, with the
#                syscall numbers of the bionic kernel headers (clang -E).
#   The 9 folder is also read in the second way, and the two results must be equal. This checks
#   the second way against the BPF of AOSP.
#
# Usage: gen-app-filters.py --clang <clang> 8.0=<libc> 8.1=<libc> 9=<libc> 10=<libc> > app-filters.txt
# =============================================================================
import argparse
import ast
import operator
import os
import re
import subprocess
import sys
import tempfile

ARCHES = ("arm64", "arm")
ALL_ARCHES = ("arm", "arm64", "mips", "mips64", "x86", "x86_64")
JGE = re.compile(r"BPF_JUMP\(BPF_JMP\|BPF_JGE\|BPF_K,\s*(\d+),\s*(\d+),\s*(\d+)\)")
ALLOW = "BPF_STMT(BPF_RET|BPF_K, SECCOMP_RET_ALLOW)"


def bpf_allowed(path):
    """The syscall numbers that the committed AOSP policy allows."""
    prog = []
    with open(path, encoding="utf-8") as f:
        body = f.read().split("filter[] = {", 1)[1].split("};", 1)[0]
    for line in body.splitlines():
        line = line.split("//", 1)[0].strip().rstrip(",")
        if not line:
            continue
        m = JGE.fullmatch(line)
        if m:
            prog.append(("jge", int(m.group(1)), int(m.group(2)), int(m.group(3))))
        elif line == ALLOW:
            prog.append(("allow",))
        else:
            sys.exit("ERROR: unknown BPF statement in %s: %s" % (path, line))

    def run(nr):
        pc = 0
        while pc < len(prog):
            op = prog[pc]
            if op[0] == "allow":
                return True
            pc += 1 + (op[2] if nr >= op[1] else op[3])
        return False  # seccomp_policy.cpp adds Disallow (SECCOMP_RET_TRAP) after the policy

    # The result changes only at a jump constant.
    edges = sorted({0} | {op[1] for op in prog if op[0] == "jge"})
    allowed = set()
    for i, lo in enumerate(edges):
        if run(lo):
            hi = edges[i + 1] if i + 1 < len(edges) else None
            if hi is None:
                sys.exit("ERROR: %s allows all syscalls above %d" % (path, lo))
            allowed.update(range(lo, hi))
    return allowed


def txt_names(path, arch):
    """genseccomp.py load_syscall_names_from_file (SysCallsTxtParser.parse_line)."""
    names = set()
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            lp, rp = line.find("("), line.rfind(")")
            func = line[:lp].split()[-1]
            if ":" in func:
                name = func.split(":")[1]
            else:
                name = func
            if "|" in func.split(":")[0]:
                name = name.split("|")[0]
            spec = line[rp + 1:].strip()
            if spec == "all":
                arches = ALL_ARCHES
            elif spec == "lp32":
                arches = [a for a in ALL_ARCHES if "64" not in a]
            elif spec == "lp64":
                arches = [a for a in ALL_ARCHES if "64" in a]
            else:
                arches = spec.split(",")
            if arch in arches:
                names.add(name)
    return names


OPS = {ast.Add: operator.add, ast.Sub: operator.sub, ast.Mult: operator.mul,
       ast.LShift: operator.lshift, ast.BitOr: operator.or_}


def arith(text):
    """A number or + - * << | of numbers; None for anything else."""
    text = re.sub(r"(?<=\d)[uUlL]+\b", "", text)
    try:
        node = ast.parse(text, mode="eval").body
    except SyntaxError:
        return None

    def ev(n):
        if isinstance(n, ast.Constant) and isinstance(n.value, int):
            return n.value
        if isinstance(n, ast.BinOp) and type(n.op) in OPS:
            return OPS[type(n.op)](ev(n.left), ev(n.right))
        raise ValueError
    try:
        return ev(node)
    except ValueError:
        return None


def syscall_numbers(libc, arch, clang):
    """genseccomp.py parse_syscall_NRs on gen_syscall_nrs.cpp, preprocessed as Android.bp does."""
    uapi = os.path.join(libc, "kernel", "uapi")
    with tempfile.TemporaryDirectory() as tmp:
        src = os.path.join(tmp, "nrs.cpp")
        with open(src, "w") as f:
            f.write("#include <asm/unistd.h>\n")
        out = subprocess.run(
            [clang, "-E", "-dD", "-nostdinc", "-x", "c++",
             "-I", os.path.join(uapi, "asm-" + arch), "-I", uapi, src],
            check=True, capture_output=True, text=True).stdout
    consts = {}
    token = re.compile(r"\b[A-Za-z_][A-Za-z0-9_]+\b")
    for line in out.splitlines():
        m = re.match(r"^\s*#define\s+([A-Za-z_][A-Za-z0-9_]+)\s+(.+?)\s*$", line)
        if not m:
            continue
        try:
            expr = token.sub(lambda t: str(consts[t.group(0)]), m.group(2))
        except KeyError:
            continue
        v = arith(expr)
        if v is not None:
            consts[m.group(1)] = v
    nrs = {}
    for name, v in consts.items():
        if name.startswith("__NR_"):
            nrs[name[len("__NR_"):]] = v
        elif name.startswith("__ARM_NR"):
            nrs[name] = v
    return nrs


def txt_allowed(libc, arch, clang):
    base = txt_names(os.path.join(libc, "SYSCALLS.TXT"), arch)
    white, black = set(), set()
    for f in ("SECCOMP_WHITELIST_COMMON.TXT", "SECCOMP_WHITELIST_APP.TXT"):
        white |= txt_names(os.path.join(libc, f), arch)
    for f in ("SECCOMP_BLACKLIST_COMMON.TXT", "SECCOMP_BLACKLIST_APP.TXT"):
        black |= txt_names(os.path.join(libc, f), arch)
    if black - base:
        sys.exit("ERROR: blacklist names not in SYSCALLS.TXT: %s" % sorted(black - base))
    nrs = syscall_numbers(libc, arch, clang)
    names = (base - black) | white
    missing = sorted(n for n in names if n not in nrs)
    if missing:
        sys.exit("ERROR: no syscall number for %s on %s" % (missing, arch))
    return {nrs[n] for n in names}


def ranges(nums):
    out, nums = [], sorted(nums)
    for n in nums:
        if out and out[-1][1] + 1 == n:
            out[-1][1] = n
        else:
            out.append([n, n])
    return " ".join(str(a) if a == b else "%d-%d" % (a, b) for a, b in out)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--clang", required=True)
    p.add_argument("libc", nargs="+", help="<version>=<bionic libc folder>")
    a = p.parse_args()
    lines = []
    for item in a.libc:
        ver, libc = item.split("=", 1)
        for arch in ARCHES:
            if ver in ("8.0", "8.1"):
                allowed = bpf_allowed(os.path.join(libc, "seccomp", arch + "_policy.cpp"))
            elif ver == "9":
                allowed = bpf_allowed(os.path.join(libc, "seccomp", arch + "_app_policy.cpp"))
                again = txt_allowed(libc, arch, a.clang)
                if again != allowed:
                    sys.exit("ERROR: 9 %s: the TXT way differs from the AOSP BPF: only BPF %s, only TXT %s"
                             % (arch, sorted(allowed - again), sorted(again - allowed)))
            else:
                allowed = txt_allowed(libc, arch, a.clang)
            lines.append("%s %s %s" % (ver, arch, ranges(allowed)))
    print(HEADER + "\n".join(lines))


HEADER = """\
# app-filters.txt: the syscalls that the Android app seccomp filter allows (K2GO-595).
# Written by gen-app-filters.py from bionic (AOSP tags android-8.0.0_r1, android-8.1.0_r1,
# android-9.0.0_r1, android-10.0.0_r1). Do not edit: run the script again.
# <android version> <arch> <allowed syscall numbers: n or first-last>
# Android puts one filter on each app process, 32-bit or 64-bit: an arm64 syscall must be on the
# arm64 list, a 32-bit ARM syscall on the arm list; any other syscall or arch gets SIGSYS.
"""

if __name__ == "__main__":
    main()
