"""Calibre over rsync (K2GO-577): the share file list, the pull into the incoming dir, the
local ingest, the /upload fallback and the discard. No rsync and no Calibre-Web run: the
transfer and the HTTP calls are fakes."""

import os
import shutil
import sqlite3
import tempfile
import unittest

from conex_core.adapters import calibre as calibre_mod
from conex_core.adapters.calibre import CalibreAdapter, build_book_item, sha256_of
from conex_core.adapters.calibreweb import (
    INGEST_ABSENT,
    INGEST_FAILED,
    INGEST_OK,
    INGEST_REFUSED,
    IngestResult,
)
from conex_core.watchdog import CANCELLED, FAILED, OK, SuperviseResult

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


def _entry(formats=("MP4", "PDF"), integrity=None, local_ref=UUID, size=50, title=None,
           authors=None):
    entry = {"app": "calibre", "bytes": size, "integrity": integrity, "title": title,
             "identity": {"localRef": local_ref, "dedup": {"line": {"formats": list(formats)}}}}
    if authors is not None:
        entry["authors"] = authors
    return entry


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


class _Adapter(CalibreAdapter):
    """Fakes the Calibre-Web calls: a scripted answer per ingest call, and /upload ids."""

    def __init__(self, db, answers=(), uploads=None, login=True):
        super().__init__(db)
        self.answers = list(answers)
        self.ingests = []
        self.meta = []
        self.uploads = uploads
        self.uploaded = None
        self.login = login

    def _client(self):
        return object() if self.login else None

    def _ingest_call(self, client, path, sha256=None, cover=None, book_id=None, title=None,
                     authors=None):
        self.ingests.append((os.path.basename(path), sha256,
                             os.path.basename(cover) if cover else None, book_id))
        self.meta.append((title, authors))
        return self.answers.pop(0)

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
        _lib, self.db = _library()
        self.partial = tempfile.mkdtemp()
        self.work = os.path.join(self.partial, "calibre", UUID)

    def test_pulls_once_then_ingests_one_book_with_its_formats(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_OK, 7), IngestResult(INGEST_OK, 7)])
        puller = _Puller()
        moved = []
        entry = _entry(integrity={"sha256": SHA}, title="Class [x1]", authors="Teacher & Aide")
        result = adapter.pull_item(entry, SOURCE, self.partial, puller, on_progress=moved.append)
        self.assertEqual(puller.calls, [(SOURCE, self.work)])
        self.assertEqual(moved, [55])
        # The first file makes the book (with the sender's sha256 and cover); the next is a format.
        self.assertEqual(adapter.ingests, [("Class - Teacher.mp4", SHA, "cover.jpg", None),
                                           ("Class - Teacher.pdf", None, None, 7)])
        # The book keeps the sender's title and authors, not names rebuilt from the file name.
        self.assertEqual(adapter.meta, [("Class [x1]", "Teacher & Aide"), (None, None)])
        self.assertEqual(result, {"ok": True, "app": "calibre", "localRef": "recv-uuid-7",
                                  "bookId": 7})
        self.assertFalse(os.path.exists(self.work))

    def test_a_failed_extra_format_keeps_the_book(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_OK, 7),
                                     IngestResult(INGEST_REFUSED, detail="format already present")])
        result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertTrue(result["ok"])
        self.assertEqual(result["formatsFailed"], ["Class - Teacher.pdf: format already present"])

    def test_transfer_drop_or_cancel_keeps_the_bytes_and_ingests_nothing(self):
        for state, reason in ((FAILED, "transfer exited with code 12"),
                              (CANCELLED, "import cancelled")):
            adapter = _Adapter(self.db)
            result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller(state))
            self.assertEqual(result["reason"], reason)
            self.assertEqual(adapter.ingests, [])
            self.assertTrue(os.path.isdir(self.work))

    def test_refused_ingest_drops_the_files_and_a_server_error_keeps_them(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_FAILED, detail="HTTP 500")])
        result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertEqual(result, {"ok": False, "reason": "calibre ingest: HTTP 500"})
        self.assertTrue(os.path.isdir(self.work))  # a Retry ingests without a new transfer
        adapter = _Adapter(self.db, [IngestResult(INGEST_REFUSED, detail="file type is not allowed")])
        result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertEqual(result, {"ok": False, "reason": "calibre ingest: file type is not allowed"})
        self.assertFalse(os.path.exists(self.work))

    def test_login_failure_keeps_the_files(self):
        result = _Adapter(self.db, login=False).pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertEqual(result["reason"], "calibre login failed")
        self.assertTrue(os.path.isdir(self.work))

    def test_no_local_ingest_falls_back_to_upload_for_small_files(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_ABSENT)], uploads=[7, 8])
        result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        self.assertEqual(adapter.uploaded, ["Class - Teacher.mp4", "Class - Teacher.pdf"])
        self.assertEqual((result["ok"], result["bookId"], result["localRef"]), (True, 7, "recv-uuid-7"))
        self.assertFalse(os.path.exists(self.work))

    def test_no_local_ingest_refuses_a_large_file_with_a_clear_reason(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_ABSENT)], uploads=[7])
        orig = calibre_mod.UPLOAD_MAX_BYTES
        calibre_mod.UPLOAD_MAX_BYTES = 25
        try:
            result = adapter.pull_item(_entry(), SOURCE, self.partial, _Puller())
        finally:
            calibre_mod.UPLOAD_MAX_BYTES = orig
        self.assertFalse(result["ok"])
        self.assertIn("Class - Teacher.mp4 is 30 bytes: too large", result["reason"])
        self.assertIn("no local ingest", result["reason"])
        self.assertIsNone(adapter.uploaded)
        self.assertNotIn("drop", result)
        self.assertFalse(os.path.exists(self.work))  # a retry fails the same way

    def test_selects_by_the_manifest_formats_and_never_ingests_sidecars(self):
        adapter = _Adapter(self.db, [IngestResult(INGEST_OK, 7)])
        puller = _Puller(files=(("Class - Teacher.mp4", 30), ("metadata.opf", 1), ("evil.sh", 3)))
        result = adapter.pull_item(_entry(formats=("MP4",)), SOURCE, self.partial, puller)
        self.assertTrue(result["ok"])
        self.assertEqual([i[0] for i in adapter.ingests], ["Class - Teacher.mp4"])

    def test_nothing_to_ingest_or_a_bad_ref_fails(self):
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
