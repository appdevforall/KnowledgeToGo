#!/usr/bin/env python3
# K2GO-613: unit tests of tools/rootfs-builder/min_kernel_scan.py, the check that no binary needs a
# newer kernel than the minimum supported kernel. Each test writes small ELF files to a tree.
import contextlib
import io
import os
import struct
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
import min_kernel_scan as mks  # noqa: E402

EM_ARM, EM_AARCH64, EM_X86_64 = 40, 183, 62


def note(name, ntype, desc):
    name = name + b"\0"
    pad = lambda b: b + b"\0" * (-len(b) % 4)  # noqa: E731
    return struct.pack("<III", len(name), len(desc), ntype) + pad(name) + pad(desc)


def abi_tag(a, b, c):
    return note(b"GNU", 1, struct.pack("<IIII", 0, a, b, c))


ANDROID = note(b"Android", 1, struct.pack("<I", 24))


def go_buildinfo(version):
    head = b"\xff Go buildinf:" + bytes([8, 2]) + b"\0" * 16
    return head + bytes([len(version)]) + version.encode()


def elf(machine=EM_ARM, e_type=3, interp=False, notes=b"", pie=False, go=None):
    """A minimal little-endian ELF file: program headers for INTERP, DYNAMIC and NOTE, and section
    headers only when a .go.buildinfo section is asked for."""
    is64 = machine == EM_AARCH64 or machine == EM_X86_64
    ehsize, phentsize, shentsize = (64, 56, 64) if is64 else (52, 32, 40)
    blobs, phdrs = [], []
    if interp:
        blobs.append((3, b"/lib/ld-linux-armhf.so.3\0"))
    dyn_fmt = "<qQ" if is64 else "<iI"
    blobs.append((2, struct.pack(dyn_fmt, 0x6FFFFFFB, 0x08000000 if pie else 0) + struct.pack(dyn_fmt, 0, 0)))
    if notes:
        blobs.append((4, notes))
    off = ehsize + phentsize * len(blobs)
    body = b""
    for p_type, data in blobs:
        if is64:
            phdrs.append(struct.pack("<IIQQQQQQ", p_type, 4, off + len(body), 0, 0, len(data), len(data), 4))
        else:
            phdrs.append(struct.pack("<IIIIIIII", p_type, off + len(body), 0, 0, len(data), len(data), 4, 4))
        body += data
    shoff, shnum, shstrndx, sections = 0, 0, 0, b""
    if go is not None:
        info = go_buildinfo(go)
        strtab = b"\0.go.buildinfo\0.shstrtab\0"
        info_off = off + len(body)
        str_off = info_off + len(info)
        body += info + strtab
        shoff = off + len(body)
        fmt = "<IIQQQQIIQQ" if is64 else "<IIIIIIIIII"
        sections = (struct.pack(fmt, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
                    + struct.pack(fmt, 1, 1, 0, 0, info_off, len(info), 0, 0, 1, 0)
                    + struct.pack(fmt, 15, 3, 0, 0, str_off, len(strtab), 0, 0, 1, 0))
        shnum, shstrndx = 3, 2
    ident = b"\x7fELF" + bytes([2 if is64 else 1, 1, 1]) + b"\0" * 9
    if is64:
        head = ident + struct.pack("<HHIQQQIHHHHHH", e_type, machine, 1, 0, ehsize, shoff, 0, ehsize,
                                   phentsize, len(blobs), shentsize, shnum, shstrndx)
    else:
        head = ident + struct.pack("<HHIIIIIHHHHHH", e_type, machine, 1, 0, ehsize, shoff, 0, ehsize,
                                   phentsize, len(blobs), shentsize, shnum, shstrndx)
    return head + b"".join(phdrs) + body + sections


class MinKernelScanTest(unittest.TestCase):

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = os.path.join(self.tmp.name, "root")
        os.makedirs(self.root)
        self.config = os.path.join(self.tmp.name, "min-kernel.txt")
        self.write_config("minimum 3.10\n")

    def tearDown(self):
        self.tmp.cleanup()

    def write_config(self, text):
        with open(self.config, "w") as f:
            f.write(text)

    def put(self, rel, data):
        path = os.path.join(self.root, rel.lstrip("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(data)
        return path

    def run_scan(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            rc = mks.main(["--root", self.root, "--config", self.config])
        return rc, out.getvalue()

    def test_static_glibc_above_the_minimum_fails(self):
        self.put("/opt/iiab/kiwix/bin/kiwix-serve", elf(EM_ARM, 2, notes=abi_tag(5, 4, 255)))
        rc, out = self.run_scan()
        self.assertEqual(rc, 1)
        self.assertIn("| armeabi-v7a | `/opt/iiab/kiwix/bin/kiwix-serve` | 5.4.255 | **FAIL** |", out)
        self.assertIn("**1 file(s) need a newer kernel and no allow line accepts them.**", out)

    def test_allow_line_accepts_the_binary(self):
        self.write_config("minimum 3.10\nallow armeabi-v7a /opt/iiab/kiwix/bin/kiwix-* 5.4.255 PRoot -k\n")
        self.put("/opt/iiab/kiwix/bin/kiwix-serve", elf(EM_ARM, 2, notes=abi_tag(5, 4, 255)))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("accepted: PRoot -k", out)
        self.assertIn("1 file(s) need a newer kernel; an allow line accepts each one", out)
        self.assertNotIn("No file needs a newer kernel", out)

    def test_allow_line_does_not_accept_a_newer_kernel(self):
        self.write_config("minimum 3.10\nallow armeabi-v7a /opt/iiab/kiwix/bin/kiwix-* 5.4.255 PRoot -k\n")
        self.put("/opt/iiab/kiwix/bin/kiwix-serve", elf(EM_ARM, 2, notes=abi_tag(6, 1, 0)))
        self.assertEqual(self.run_scan()[0], 1)

    def test_allow_line_is_for_one_abi(self):
        self.write_config("minimum 3.10\nallow armeabi-v7a /opt/iiab/kiwix/bin/kiwix-* 5.4.255 PRoot -k\n")
        self.put("/opt/iiab/kiwix/bin/kiwix-serve", elf(EM_AARCH64, 2, notes=abi_tag(5, 4, 255)))
        self.assertEqual(self.run_scan()[0], 1)

    def test_minimum_is_the_one_setting(self):
        self.put("/usr/bin/x", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 17, 0)))
        self.assertEqual(self.run_scan()[0], 1)
        self.write_config("minimum 3.18\n")
        self.assertEqual(self.run_scan()[0], 0)

    def test_debian_programs_and_libraries_pass(self):
        self.put("/usr/bin/node", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0)))
        self.put("/usr/lib/arm-linux-gnueabihf/libc.so.6", elf(EM_ARM, 3, notes=abi_tag(3, 2, 0)))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("| armeabi-v7a | dynamic | glibc | 3.2.0 | 1 | `/usr/bin/node` |", out)
        self.assertIn("| armeabi-v7a | library | glibc | 3.2.0 | 1 |", out)

    def test_bionic_is_for_the_kernel_matrix(self):
        self.put("/arm64-v8a/libproot.so", elf(EM_AARCH64, 3, notes=ANDROID, pie=True))
        self.put("/arm64-v8a/libaria2c.so", elf(EM_AARCH64, 3, interp=True, notes=ANDROID))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("| arm64-v8a | static | bionic | kernel matrix only | 1 |", out)
        self.assertIn("| arm64-v8a | dynamic | bionic | phone libc | 1 |", out)

    def test_go_version_gives_the_kernel(self):
        self.put("/library/forgejo/bin/forgejo", elf(EM_ARM, 2, go="go1.26.1"))
        self.put("/opt/iiab/maps/pmtiles", elf(EM_ARM, 2, go="go1.22.3"))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("| armeabi-v7a | static | Go 1.26 | 3.2.0 | 1 |", out)
        self.assertIn("| armeabi-v7a | static | Go 1.22 | 2.6.32 | 1 |", out)
        self.write_config("minimum 3.0\n")
        rc, out = self.run_scan()
        self.assertEqual(rc, 1)
        self.assertIn("`/library/forgejo/bin/forgejo` | 3.2.0 | **FAIL**", out)

    def test_other_files_are_not_checked(self):
        self.put("/usr/bin/x86tool", elf(EM_X86_64, 2, notes=abi_tag(6, 1, 0)))
        self.put("/library/zims/a.zim", b"ZIM\x04" + b"\0" * 100)
        target = self.put("/usr/bin/ok", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0)))
        try:
            os.symlink(target, os.path.join(self.root, "usr/bin/link"))
        except (OSError, NotImplementedError):
            pass
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertNotIn("x86tool", out)
        self.assertIn("| 1 | `/usr/bin/ok` |", out)

    def test_no_arm_file_is_an_error(self):
        self.put("/a.txt", b"text")
        self.assertEqual(self.run_scan()[0], 2)

    def test_bad_config_is_an_error(self):
        self.put("/usr/bin/ok", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0)))
        for text in ("", "minimum 3.x\n", "minimum 3.10\nallow x86 /a 1.0 r\n", "minimum 3.10\nallow arm64-v8a /a 1.0\n"):
            self.write_config(text)
            self.assertEqual(self.run_scan()[0], 2, text)

    def test_hash_in_a_reason_stays(self):
        self.write_config("# comment\nminimum 3.10\nallow armeabi-v7a /opt/x 5.4.255 fixed in PR #850\n")
        self.put("/opt/x", elf(EM_ARM, 2, notes=abi_tag(5, 4, 255)))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("accepted: fixed in PR #850", out)

    def test_bad_elf_is_listed_not_dropped(self):
        self.put("/usr/bin/ok", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0)))
        good = elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0))
        self.put("/usr/bin/cut", good[:60])    # an ARM ELF header with no room for its 64-bit fields
        self.put("/usr/bin/cut64", elf(EM_AARCH64, 2, notes=abi_tag(3, 2, 0))[:56])
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("file(s) could not be read", out)
        self.assertIn("| `/usr/bin/cut64` |", out)

    def test_static_file_with_no_note_is_named(self):
        self.put("/usr/bin/ok", elf(EM_ARM, 3, interp=True, notes=abi_tag(3, 2, 0)))
        self.put("/usr/bin/musl", elf(EM_ARM, 2))
        rc, out = self.run_scan()
        self.assertEqual(rc, 0)
        self.assertIn("1 static file(s) have no kernel note: the scan cannot check them.", out)

    def test_path_cannot_break_the_table(self):
        # Windows refuses '|' in a file name, so this test calls report() with the path.
        out = mks.report("t", "/r", (3, 10, 0), {}, [("armeabi-v7a", "/usr/bin/a|b`c", (5, 4, 0), None)])
        self.assertIn("| armeabi-v7a | `/usr/bin/a\\|b'c` | 5.4.0 | **FAIL** |", out)

    def test_shipped_config_reads(self):
        minimum, allow = mks.read_config(mks.DEFAULT_CONFIG)
        self.assertGreaterEqual(minimum, (3, 10, 0))
        self.assertTrue(all(reason for _, _, _, reason in allow))


if __name__ == "__main__":
    unittest.main(verbosity=2)
