"""Calibre over rsync (K2GO-577): the share file list, the pull into the library volume, the
direct add to metadata.db (option a1), the /upload fallback and the discard. No rsync runs: the
transfer is a fake. The receiver library is a real SQLite file with Calibre's insert trigger."""

import os
import shutil
import sqlite3
import tempfile
import unittest
from unittest import mock

from conex_core.adapters import calibre as calibre_mod
from conex_core.adapters import calibre_library
from conex_core.adapters.calibre import CalibreAdapter, build_book_item, sha256_of
from conex_core.watchdog import CANCELLED, FAILED, OK, SuperviseResult
from tests.calibre_schema import make_library, rows

SHA = "a" * 64
SOURCE = {"host": "192.168.43.1", "port": 9873, "module": "abc-0", "token": "tok"}
BOOK_DIR = "Teacher/Class [x1] (1)"
UUID = "0d6f6a8e-1c2b-4c4e-9a52-7f1f1a2b3c4d"


def _library(sha256=SHA):
    """A Calibre library: one book (id 1) with a MP4 and a PDF, a cover and a sha256 id."""
    lib = tempfile.mkdtemp()
    os.makedirs(os.path.join(lib, BOOK_DIR))
    for name, data in (("Class - Teacher.mp4", b"v" * 30), ("Class - Teacher.pdf", b"p" * 20),
                       ("cover.jpg", b"c" * 5), ("metadata.opf", b"o")):
        with open(os.path.join(lib, BOOK_DIR, name), "wb") as f:
            f.write(data)
    db = os.path.join(lib, "metadata.db")
    con = sqlite3.connect(db)
    con.executescript("""
        CREATE TABLE books (id INTEGER PRIMARY KEY, title TEXT, sort TEXT, path TEXT, uuid TEXT);
        CREATE TABLE data (id INTEGER PRIMARY KEY, book INTEGER, format TEXT, uncompressed_size INTEGER, name TEXT);
        CREATE TABLE authors (id INTEGER PRIMARY KEY, name TEXT);
        CREATE TABLE books_authors_link (id INTEGER PRIMARY KEY, book INTEGER, author INTEGER);
        CREATE TABLE identifiers (id INTEGER PRIMARY KEY, book INTEGER, type TEXT, val TEXT);
        INSERT INTO authors (id, name) VALUES (1, 'Teacher');
        INSERT INTO books_authors_link (book, author) VALUES (1, 1);
        INSERT INTO data (book, format, uncompressed_size, name) VALUES (1, 'MP4', 30, 'Class - Teacher'), (1, 'PDF', 20, 'Class - Teacher');
    """)
    con.execute("INSERT INTO books VALUES (1, 'Class', 'Class', ?, ?)", (BOOK_DIR, UUID))
    con.execute("INSERT INTO books VALUES (7, 'Received', 'Received', 'x/y (7)', 'recv-uuid-7')")
    if sha256:
        con.execute("INSERT INTO identifiers (book, type, val) VALUES (1, 'sha256', ?)", (sha256,))
    con.commit()
    con.close()
    return lib, db


def _entry(formats=("MP4", "PDF"), integrity=None, local_ref=UUID, size=50, title=None):
    return {"app": "calibre", "bytes": size, "integrity": integrity, "title": title,
            "identity": {"localRef": local_ref, "dedup": {"line": {"formats": list(formats)}}}}


class _Puller:
    """Writes the sender's book tree into the pull dir, as rsync would."""

    def __init__(self, state=OK, files=(("Class - Teacher.mp4", 30), ("Class - Teacher.pdf", 20),
                                        ("cover.jpg", 5))):
        self.state = state
        self.files = files
        self.calls = []

    def pull_dir(self, source, dest_dir, should_cancel=None, on_progress=None):
        self.calls.append((source, dest_dir))
        book = os.path.join(dest_dir, "Teacher", "Class [x1] (1)")
        os.makedirs(book, exist_ok=True)
        for name, size in self.files:
            with open(os.path.join(book, name), "wb") as f:
                f.write(b"x" * size)
        if on_progress:
            on_progress(sum(size for _n, size in self.files))
        if self.state == OK:
            return SuperviseResult(OK, 0, "ok")
        return SuperviseResult(self.state, 12, "exited with code 12")


def _receiver():
    """An empty receiver library (real schema) and its partial dir on the same volume."""
    root = tempfile.mkdtemp()
    db = os.path.join(root, "metadata.db")
    make_library(db)
    return root, db, os.path.join(root, ".conex-partial")


def _break_layout(db):
    con = sqlite3.connect(db)
    con.execute("ALTER TABLE books RENAME COLUMN has_cover TO cover_flag")
    con.commit()
    con.close()


class _Adapter(CalibreAdapter):
    """A real direct add; /upload is a fake that records the files and returns book ids."""

    def __init__(self, db, uploads=None):
        super().__init__(db)
        self.uploads = uploads
        self.uploaded = None

    def _upload_files(self, files):
        self.uploaded = [os.path.basename(f) for f in files]
        return self.uploads or []


class ManifestTests(unittest.TestCase):
    def test_sha256_identifier_travels_as_integrity(self):
        _lib, db = _library()
        item = CalibreAdapter(db).get(UUID)
        self.assertEqual(item.integrity, {"sha256": SHA})
        self.assertEqual(item.to_json()["integrity"], {"sha256": SHA})

    def test_no_or_bad_sha256_gives_no_integrity(self):
        _lib, db = _library(sha256=None)
        self.assertIsNone(CalibreAdapter(db).get(UUID).integrity)
        self.assertIsNone(build_book_item("u", "t", "a", "EPUB", 1, None, "not-a-hash").integrity)
        self.assertEqual(build_book_item("u", "t", "a", "EPUB", 1, None, SHA.upper()).integrity,
                         {"sha256": SHA})

    def test_sha256_of_reads_only_a_valid_hash(self):
        self.assertEqual(sha256_of(_entry(integrity={"sha256": SHA.upper()})), SHA)
        for integrity in (None, {}, {"sha256": "abc"}, {"sha256": 5}, "x"):
            self.assertIsNone(sha256_of(_entry(integrity=integrity)), integrity)


class ShareFilesTests(unittest.TestCase):
    def test_serves_the_formats_and_the_cover_relative_to_the_library(self):
        lib, db = _library()
        files = CalibreAdapter(db).share_files(UUID)
        self.assertEqual(files.root, os.path.realpath(lib))
        self.assertEqual(files.files, [f"{BOOK_DIR}/Class - Teacher.mp4", f"{BOOK_DIR}/Class - Teacher.pdf",
                                       f"{BOOK_DIR}/cover.jpg"])

    def test_a_jpg_book_lists_its_cover_once(self):
        lib, db = _library()
        os.rename(os.path.join(lib, BOOK_DIR, "Class - Teacher.pdf"), os.path.join(lib, BOOK_DIR, "Class - Teacher.jpg"))
        con = sqlite3.connect(db)
        con.execute("UPDATE data SET format = 'JPG' WHERE format = 'PDF'")
        con.commit()
        con.close()
        files = CalibreAdapter(db).share_files(UUID).files
        self.assertEqual(files.count(f"{BOOK_DIR}/cover.jpg"), 1)
        self.assertIn(f"{BOOK_DIR}/Class - Teacher.jpg", files)

    def test_no_cover_is_fine(self):
        lib, db = _library()
        os.remove(os.path.join(lib, BOOK_DIR, "cover.jpg"))
        self.assertNotIn(f"{BOOK_DIR}/cover.jpg", CalibreAdapter(db).share_files(UUID).files)

    def test_unknown_book_or_no_content_file_is_not_shared(self):
        lib, db = _library()
        self.assertIsNone(CalibreAdapter(db).share_files("no-such-uuid"))
        os.remove(os.path.join(lib, BOOK_DIR, "Class - Teacher.pdf"))
        os.remove(os.path.join(lib, BOOK_DIR, "Class - Teacher.mp4"))
        self.assertIsNone(CalibreAdapter(db).share_files(UUID))  # no content file left


class PullItemTests(unittest.TestCase):
    def setUp(self):
        self.root, self.db, self.partial = _receiver()
        self.work = os.path.join(self.partial, "calibre", UUID)

    def test_pulls_once_then_adds_one_book_with_its_formats_cover_and_sha256(self):
        puller = _Puller()
        moved = []
        result = _Adapter(self.db).pull_item(
            _entry(integrity={"sha256": SHA}, title="The Class"), SOURCE, self.partial, puller,
            on_progress=moved.append)
        self.assertEqual(puller.calls, [(SOURCE, self.work)])
        self.assertEqual(moved, [55])
        book_id, uuid, path, has_cover = rows(self.db, "SELECT id, uuid, path, has_cover FROM books")[0]
        self.assertEqual(result, {"ok": True, "app": "calibre", "localRef": uuid, "bookId": book_id})
        self.assertNotEqual(uuid, UUID)  # the RECEIVER's book, not the sender's
        # Title from the manifest, author from the sender's author dir.
        self.assertEqual(path, f"Teacher/The Class ({book_id})")
        self.assertEqual(has_cover, 1)
        self.assertEqual(sorted(r[0] for r in rows(self.db, "SELECT format FROM data")), ["MP4", "PDF"])
        self.assertEqual(rows(self.db, "SELECT val FROM identifiers WHERE type = 'sha256'"), [(SHA,)])
        self.assertEqual(sorted(os.listdir(os.path.join(self.root, "Teacher", f"The Class ({book_id})"))),
                         ["The Class - Teacher.mp4", "The Class - Teacher.pdf", "cover.jpg"])
        self.assertFalse(os.path.exists(self.work))

    def test_transfer_drop_or_cancel_keeps_the_bytes_and_adds_nothing(self):
        for state, reason in ((FAILED, "transfer exited with code 12"),
                              (CANCELLED, "import cancelled")):
            result = _Adapter(self.db).pull_item(_entry(), SOURCE, self.partial, _Puller(state))
            self.assertEqual(result["reason"], reason)
            self.assertEqual(rows(self.db, "SELECT COUNT(*) FROM books"), [(0,)])
            self.assertTrue(os.path.isdir(self.work))

    def test_a_locked_library_keeps_the_bytes_for_a_retry(self):
        other = sqlite3.connect(self.db, isolation_level=None)
        other.execute("BEGIN IMMEDIATE")  # Calibre-Web in the middle of a write
        try:
            with mock.patch.object(calibre_library, "BUSY_TIMEOUT_SECONDS", 0.2):
                result = _Adapter(self.db).pull_item(_entry(), SOURCE, self.partial, _Puller())
        finally:
            other.execute("ROLLBACK")
            other.close()
        self.assertFalse(result["ok"])
        self.assertIn("locked", result["reason"])
        self.assertEqual(sum(len(names) for _d, _s, names in os.walk(self.work)), 3)
        self.assertTrue(_Adapter(self.db).pull_item(_entry(), SOURCE, self.partial, _Puller())["ok"])

    def test_unknown_layout_falls_back_to_upload_for_small_files(self):
        _break_layout(self.db)
        adapter = _Adapter(self.db, uploads=[7, 8])
        result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertEqual(adapter.uploaded, ["Class - Teacher.mp4", "Class - Teacher.pdf"])
        self.assertEqual((result["ok"], result["bookId"]), (True, 7))
        self.assertFalse(os.path.exists(self.work))

    def test_unknown_layout_refuses_a_large_file_with_a_clear_reason(self):
        _break_layout(self.db)
        adapter = _Adapter(self.db, uploads=[7])
        with mock.patch.object(calibre_mod, "UPLOAD_MAX_BYTES", 25):
            result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertFalse(result["ok"])
        self.assertIn("Class - Teacher.mp4 is 30 bytes: too large", result["reason"])
        self.assertIn("layout is unknown", result["reason"])
        self.assertIsNone(adapter.uploaded)
        self.assertNotIn("drop", result)
        self.assertFalse(os.path.exists(self.work))  # a retry fails the same way

    def test_selects_by_the_manifest_formats_and_never_adds_sidecars(self):
        puller = _Puller(files=(("Class - Teacher.mp4", 30), ("metadata.opf", 1), ("evil.sh", 3)))
        result = _Adapter(self.db).pull_item(_entry(formats=("MP4",)), SOURCE, self.partial, puller)
        self.assertTrue(result["ok"])
        self.assertEqual(rows(self.db, "SELECT format FROM data"), [("MP4",)])
        # No title in the entry: the file stem is the title.
        self.assertEqual(rows(self.db, "SELECT title FROM books"), [("Class - Teacher",)])

    def test_nothing_to_add_or_a_bad_ref_fails(self):
        adapter = _Adapter(self.db)
        result = adapter.pull_item(_entry(formats=("EPUB",)), SOURCE, self.partial, _Puller())
        self.assertEqual(result["reason"], "no book files in the share")
        for ref in ("../x", "", "a/b"):
            self.assertEqual(adapter.pull_item(_entry(local_ref=ref), SOURCE, self.partial,
                                               _Puller())["reason"], "invalid localRef")


class DiscardTests(unittest.TestCase):
    def test_discard_drops_the_pull_dir(self):
        _lib, db = _library()
        partial = tempfile.mkdtemp()
        work = os.path.join(partial, "calibre", UUID, "Teacher")
        os.makedirs(work)
        with open(os.path.join(work, "x.mp4"), "wb") as f:
            f.write(b"x" * 9)
        adapter = CalibreAdapter(db)
        self.assertEqual(adapter.discard_pull(_entry(), partial), {"ok": True, "freedBytes": 9})
        self.assertFalse(os.path.exists(os.path.join(partial, "calibre", UUID)))
        self.assertEqual(adapter.discard_pull(_entry(), partial), {"ok": True, "freedBytes": 0})
        self.assertFalse(adapter.discard_pull(_entry(local_ref=".."), partial)["ok"])
        shutil.rmtree(partial, ignore_errors=True)


if __name__ == "__main__":
    unittest.main()
