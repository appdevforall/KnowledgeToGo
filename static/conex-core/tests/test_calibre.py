import os
import sqlite3
import tempfile
import unittest

import io
import json
import tarfile
from unittest import mock

import conex_core.adapters.calibre as calibre_mod
from conex_core.adapters.calibre import (
    CalibreAdapter, _content_files, build_book_item, display_meta,
)
from conex_core.adapters.calibreweb import (
    INGEST_ABSENT,
    INGEST_OK,
    INGEST_REFUSED,
    IngestResult,
    resolve_calibre_credentials,
)
from conex_core.model import SOFT


class DisplayMetaTest(unittest.TestCase):
    def test_the_manifest_carries_the_raw_authors_only_for_calibre(self):
        item = build_book_item("u-1", "The Hobbit", "J. R. R. Tolkien & C. Tolkien", "EPUB", 1, None)
        self.assertEqual(item.to_json()["authors"], "J. R. R. Tolkien & C. Tolkien")
        self.assertNotIn("authors", build_book_item("u-2", "T", None, "EPUB", 1, None).to_json())

    def test_title_and_authors_from_the_entry(self):
        entry = {"title": " The Hobbit ", "authors": "Tolkien", "identity": {"localRef": "u-1"}}
        self.assertEqual(display_meta(entry), ("The Hobbit", "Tolkien"))
        # A book with no title is listed by its uuid: that is not a title. An older sender has
        # no authors key.
        self.assertEqual(display_meta({"title": "u-1", "identity": {"localRef": "u-1"}}), (None, None))
        self.assertEqual(display_meta({"title": "  ", "authors": 7}), (None, None))

    def test_names_the_route_would_refuse_are_cleaned(self):
        # The route refuses control characters and more than 1024 characters: a valid book must
        # not fail on its name.
        title, authors = display_meta({"title": "Line\none\ttwo\x7f", "authors": "A" * 2000})
        self.assertEqual(title, "Line one two")
        self.assertEqual(authors, "A" * 1024)
        self.assertEqual(display_meta({"title": "\n\r"}), (None, None))


class BuildBookItemTest(unittest.TestCase):
    def test_soft_identity_with_formats_and_external_id(self):
        item = build_book_item("u-1", "The Hobbit", "Tolkien", "PDF,EPUB", 3000, "9780261103344")
        self.assertEqual(item.app, "calibre")
        self.assertEqual(item.kind, "book")
        self.assertEqual(item.bytes, 3000)
        self.assertEqual(item.identity.local_ref, "u-1")
        self.assertEqual(item.identity.dedup.id_kind, SOFT)
        self.assertEqual(item.identity.dedup.build, "9780261103344")
        self.assertEqual(
            item.identity.dedup.line,
            {"title": "the hobbit", "authors": "tolkien", "formats": ["EPUB", "PDF"], "bytes": 3000},
        )

    def test_no_formats_no_id_no_authors(self):
        item = build_book_item("u-2", "Untitled", None, None, 0, None)
        self.assertIsNone(item.identity.dedup.build)
        self.assertEqual(item.identity.dedup.line["authors"], "")
        self.assertEqual(item.identity.dedup.line["formats"], [])
        self.assertEqual(item.bytes, 0)

    def test_missing_title_falls_back_to_uuid(self):
        item = build_book_item("u-3", None, None, "EPUB", 10, None)
        self.assertEqual(item.title, "u-3")


def _make_db(path, book_path="Tolkien/The Hobbit (1)"):
    con = sqlite3.connect(path)
    con.executescript("""
        CREATE TABLE books (id INTEGER PRIMARY KEY, title TEXT, sort TEXT, path TEXT, uuid TEXT);
        CREATE TABLE data (id INTEGER PRIMARY KEY, book INTEGER, format TEXT, uncompressed_size INTEGER, name TEXT);
        CREATE TABLE authors (id INTEGER PRIMARY KEY, name TEXT);
        CREATE TABLE books_authors_link (id INTEGER PRIMARY KEY, book INTEGER, author INTEGER);
        CREATE TABLE identifiers (id INTEGER PRIMARY KEY, book INTEGER, type TEXT, val TEXT);
        INSERT INTO authors (id, name) VALUES (1, 'J.R.R. Tolkien');
        INSERT INTO books_authors_link (book, author) VALUES (1, 1);
        INSERT INTO data (book, format, uncompressed_size, name) VALUES (1, 'EPUB', 1000, 'hobbit'), (1, 'PDF', 2000, 'hobbit');
        INSERT INTO identifiers (book, type, val) VALUES (1, 'isbn', '9780261103344');
    """)
    con.execute(
        "INSERT INTO books (id, title, sort, path, uuid) VALUES (1, 'The Hobbit', 'Hobbit, The', ?, 'u-1')",
        (book_path,),
    )
    con.commit()
    con.close()


class CalibreAdapterEndToEndTest(unittest.TestCase):
    def test_list_builds_soft_identity_from_db(self):
        with tempfile.TemporaryDirectory() as d:
            db = os.path.join(d, "metadata.db")
            _make_db(db)
            adapter = CalibreAdapter(db)
            self.assertTrue(adapter.is_installed())
            items = adapter.list()
            self.assertEqual(len(items), 1)
            it = items[0]
            self.assertEqual(it.identity.local_ref, "u-1")
            self.assertEqual(it.bytes, 3000)  # EPUB 1000 + PDF 2000
            self.assertEqual(it.identity.dedup.build, "9780261103344")
            self.assertEqual(it.identity.dedup.line["formats"], ["EPUB", "PDF"])
            self.assertEqual(it.identity.dedup.line["authors"], "j.r.r. tolkien")

    def test_get_single_book(self):
        with tempfile.TemporaryDirectory() as d:
            db = os.path.join(d, "metadata.db")
            _make_db(db)
            adapter = CalibreAdapter(db)
            self.assertIsNotNone(adapter.get("u-1"))
            self.assertIsNone(adapter.get("nope"))

    def test_absent_db_not_installed(self):
        adapter = CalibreAdapter("/no/such/metadata.db")
        self.assertFalse(adapter.is_installed())
        self.assertEqual(adapter.list(), [])


class CalibreExportTest(unittest.TestCase):
    def test_prepare_export_is_direct_with_total_bytes(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            os.makedirs(os.path.join(lib, "Tolkien", "The Hobbit (1)"))
            plan = CalibreAdapter(db).prepare_export("u-1")
            self.assertIsNotNone(plan)
            self.assertFalse(plan.stages)  # a book dir streams directly
            self.assertEqual(plan.total_bytes, 3000)  # 1000 EPUB + 2000 PDF
            self.assertEqual(plan.filename, "u-1.tar")

    def test_open_fetch_tars_the_book_dir(self):
        import io
        import tarfile

        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            book_dir = os.path.join(lib, "Tolkien", "The Hobbit (1)")
            os.makedirs(book_dir)
            with open(os.path.join(book_dir, "hobbit.epub"), "wb") as f:
                f.write(b"EPUBDATA")
            with open(os.path.join(book_dir, "cover.jpg"), "wb") as f:
                f.write(b"JPG")

            stream = CalibreAdapter(db).open_fetch("u-1")
            self.assertIsNotNone(stream)
            self.assertEqual(stream.filename, "u-1.tar")
            blob = b"".join(stream.chunks)
            with tarfile.open(fileobj=io.BytesIO(blob), mode="r") as tar:
                names = sorted(m.name for m in tar.getmembers() if m.isfile())
                self.assertEqual(names, ["u-1/cover.jpg", "u-1/hobbit.epub"])

    def test_export_missing_book_or_dir_is_none(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)  # row exists but the book dir was never created
            adapter = CalibreAdapter(db)
            self.assertIsNone(adapter.prepare_export("u-1"))
            self.assertIsNone(adapter.prepare_export("no-such-uuid"))
            self.assertIsNone(adapter.open_fetch("u-1"))

    def test_export_rejects_traversal_path(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            # a malicious books.path must not escape the library root.
            _make_db(db, book_path="../../etc")
            self.assertIsNone(CalibreAdapter(db).prepare_export("u-1"))
            self.assertIsNone(CalibreAdapter(db).open_fetch("u-1"))


class CalibreCheckTest(unittest.TestCase):
    def test_soft_match_is_advisory_same_version_else_absent(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            adapter = CalibreAdapter(db)
            self.assertEqual(adapter.id_kind, SOFT)
            self.assertEqual(
                adapter.check({"line": {"title": "the hobbit", "authors": "j.r.r. tolkien"}}),
                "SAME_VERSION",
            )
            self.assertEqual(adapter.check({"line": {"title": "other", "authors": "x"}}), "ABSENT")


class ContentFilesTest(unittest.TestCase):
    def test_selects_by_format_else_excludes_sidecars(self):
        with tempfile.TemporaryDirectory() as d:
            for name in ["hobbit.epub", "hobbit.pdf", "cover.jpg", "metadata.opf"]:
                with open(os.path.join(d, name), "wb") as f:
                    f.write(b"x")
            by_format = sorted(os.path.basename(p) for p in _content_files(d, {"epub", "pdf"}))
            self.assertEqual(by_format, ["hobbit.epub", "hobbit.pdf"])
            no_format = sorted(os.path.basename(p) for p in _content_files(d, set()))
            self.assertEqual(no_format, ["hobbit.epub", "hobbit.pdf"])  # cover/opf excluded


class ResolveCredentialsTest(unittest.TestCase):
    def setUp(self):
        self._saved = {k: os.environ.pop(k, None) for k in ("K2GO_CALIBRE_USER", "K2GO_CALIBRE_PASS")}

    def tearDown(self):
        for k, v in self._saved.items():
            if v is not None:
                os.environ[k] = v
            else:
                os.environ.pop(k, None)

    def test_env_wins(self):
        os.environ["K2GO_CALIBRE_USER"] = "envuser"
        os.environ["K2GO_CALIBRE_PASS"] = "envpass"
        self.assertEqual(resolve_calibre_credentials("/no/file"), ("envuser", "envpass"))

    def test_file_then_default(self):
        with tempfile.TemporaryDirectory() as d:
            store = os.path.join(d, "credentials.json")
            with open(store, "w") as f:
                json.dump({"calibre": {"username": "fileuser", "password": "filepass"}}, f)
            self.assertEqual(resolve_calibre_credentials(store), ("fileuser", "filepass"))
            self.assertEqual(resolve_calibre_credentials("/no/such/file"), ("Admin", "changeme"))


class _IngestStubCalibre(CalibreAdapter):
    """Fakes the Calibre-Web seams: the login, POST /k2go/ingest and /upload."""

    def __init__(self, *args, answers=(), **kwargs):
        super().__init__(*args, **kwargs)
        self.answers = list(answers)
        self.calls = []

    def _client(self):
        return object()

    def _ingest_call(self, client, path, sha256=None, cover=None, book_id=None, title=None,
                     authors=None):
        self.calls.append({"path": path, "sha256": sha256, "cover": cover, "book_id": book_id,
                           "title": title, "authors": authors, "exists": os.path.isfile(path)})
        return self.answers.pop(0) if self.answers else IngestResult(INGEST_OK, 1)

    def _upload_files(self, files):
        self.uploaded = sorted(os.path.basename(f) for f in files)
        return [1] * len(files)  # the receiver's book id (the test db holds book 1)


def _book_tar(tar_path, uuid, names):
    with tarfile.open(tar_path, "w") as t:
        for name in names:
            data = b"book-bytes"
            ti = tarfile.TarInfo(f"{uuid}/{name}")
            ti.size = len(data)
            t.addfile(ti, io.BytesIO(data))


class CalibreImportTest(unittest.TestCase):
    def _adapter(self, d, answers=()):
        db = os.path.join(d, "metadata.db")
        _make_db(db)
        return _IngestStubCalibre(db, staging_dir=os.path.join(d, "staging"),
                                  partial_dir=os.path.join(d, ".conex-partial"), answers=answers)

    def test_import_ingests_one_book_from_the_incoming_dir_with_no_size_limit(self):
        # D5: no size block by policy. A file above the /upload limit goes in by the local ingest.
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["film.mp4", "film.pdf", "cover.jpg", "metadata.opf"])
            adapter = self._adapter(d)
            entry = {"title": "Film", "bytes": 10 ** 10, "integrity": {"sha256": "c" * 64},
                     "identity": {"localRef": "u-1", "dedup": {"line": {"formats": ["MP4", "PDF"]}}}}
            with mock.patch.object(calibre_mod, "UPLOAD_MAX_BYTES", 5):
                result = adapter.import_item(entry, tar_path)
            self.assertTrue(result["ok"], result)
            self.assertEqual((result["bookId"], result["localRef"]), (1, "u-1"))
            self.assertFalse(hasattr(adapter, "uploaded"))
            first, second = adapter.calls
            incoming = os.path.join(d, ".conex-partial", "calibre") + os.sep
            self.assertTrue(first["path"].startswith(incoming) and first["exists"])
            self.assertEqual(os.path.basename(first["path"]), "film.mp4")
            self.assertEqual((first["sha256"], os.path.basename(first["cover"])), ("c" * 64, "cover.jpg"))
            # An older sender carries no authors: the route keeps what it reads from the file.
            self.assertEqual((first["title"], first["authors"]), ("Film", None))
            self.assertEqual((os.path.basename(second["path"]), second["book_id"]), ("film.pdf", 1))
            self.assertEqual(os.listdir(incoming), [])  # the extract dir is removed

    def test_import_without_the_route_uses_upload_for_a_small_file(self):
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["hobbit.epub", "cover.jpg", "metadata.opf"])
            adapter = self._adapter(d, answers=[IngestResult(INGEST_ABSENT, detail="no route")])
            entry = {"identity": {"localRef": "u-1", "dedup": {"line": {"formats": ["EPUB"]}}}}
            result = adapter.import_item(entry, tar_path)
            self.assertTrue(result["ok"])
            self.assertEqual(result["uploaded"], 1)
            self.assertEqual(adapter.uploaded, ["hobbit.epub"])
            # The RECEIVER's book: its id from the upload answer, its uuid from metadata.db.
            self.assertEqual((result["bookId"], result["localRef"]), (1, "u-1"))

    def test_import_without_the_route_refuses_a_large_file_with_the_reason(self):
        # The only refusal left: the route is absent AND the file is too large for /upload.
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["film.mp4"])  # 10 bytes
            adapter = self._adapter(d, answers=[IngestResult(INGEST_ABSENT, detail="no route")])
            entry = {"identity": {"localRef": "u-1", "dedup": {"line": {"formats": ["MP4"]}}}}
            with mock.patch.object(calibre_mod, "UPLOAD_MAX_BYTES", 5):
                result = adapter.import_item(entry, tar_path)
            self.assertFalse(result["ok"])
            self.assertIn("film.mp4 is 10 bytes", result["reason"])
            self.assertIn("no local ingest", result["reason"])
            self.assertNotIn("drop", result)
            self.assertFalse(hasattr(adapter, "uploaded"))

    def test_import_reports_a_refusal_of_the_route(self):
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["hobbit.epub"])
            adapter = self._adapter(d, answers=[IngestResult(INGEST_REFUSED, detail="type")])
            result = adapter.import_item({"identity": {"localRef": "u-1"}}, tar_path)
            self.assertFalse(result["ok"])
            self.assertIn("calibre ingest: type", result["reason"])
            self.assertNotIn("drop", result)

    def test_import_fails_when_calibre_refused_every_upload(self):
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["hobbit.epub"])

            class _Refused(_IngestStubCalibre):
                def _upload_files(self, files):
                    return []  # Calibre-Web answered 200 with the index location

            db = os.path.join(d, "metadata.db")
            _make_db(db)
            adapter = _Refused(db, partial_dir=os.path.join(d, ".conex-partial"),
                               answers=[IngestResult(INGEST_ABSENT)])
            result = adapter.import_item({"identity": {"localRef": "u-1"}}, tar_path)
            self.assertFalse(result["ok"])

    def test_import_rejects_bad_archive(self):
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "evil.tar")
            with tarfile.open(tar_path, "w") as t:
                data = b"x"
                ti = tarfile.TarInfo("../escape")
                ti.size = len(data)
                t.addfile(ti, io.BytesIO(data))
            adapter = self._adapter(d)
            result = adapter.import_item({"identity": {"localRef": "u-1"}}, tar_path)
            self.assertFalse(result["ok"])
            self.assertEqual(adapter.calls, [])

    def test_import_fails_cleanly_on_extract_oserror(self):
        # A real ENOSPC or IO error during extraction must return a clean failure, not raise:
        # no free-space preflight runs (the box runs under proot, whose statvfs under-reports
        # free space). The reason carries the OS message so the app can detect "no space".
        with tempfile.TemporaryDirectory() as d:
            tar_path = os.path.join(d, "book.tar")
            _book_tar(tar_path, "u-1", ["hobbit.epub"])
            adapter = self._adapter(d)
            entry = {"identity": {"localRef": "u-1", "dedup": {"line": {"formats": ["EPUB"]}}}}

            def boom(*_a, **_k):
                raise OSError(28, "No space left on device")

            with mock.patch.object(calibre_mod, "safe_extract_tar", boom):
                result = adapter.import_item(entry, tar_path)
            self.assertFalse(result["ok"])
            self.assertIn("No space left on device", result["reason"])
            self.assertEqual(result["code"], "no_space")


class _DeleteStubCalibre(CalibreAdapter):
    """Overrides the Calibre-Web seam so delete delegation is testable without a live service."""

    def __init__(self, *args, succeed=True, **kwargs):
        super().__init__(*args, **kwargs)
        self._succeed = succeed

    def _remove_book(self, book_id):
        self.removed = book_id
        return self._succeed


class CalibreBookIdTest(unittest.TestCase):
    def test_resolves_integer_id_from_uuid(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            adapter = CalibreAdapter(db)
            self.assertEqual(adapter._book_id("u-1"), 1)
            self.assertIsNone(adapter._book_id("nope"))


class CalibreDeleteTest(unittest.TestCase):
    def test_delete_delegates_to_calibreweb_by_integer_id(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            adapter = _DeleteStubCalibre(db)
            result = adapter.delete("u-1")
            self.assertTrue(result["ok"])
            self.assertEqual(adapter.removed, 1)  # the integer library id, not the uuid
            # A book is self-contained, so freedBytes is its known size (EPUB 1000 + PDF 2000).
            self.assertEqual(result["freedBytes"], 3000)

    def test_delete_missing_book_is_not_ok(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            result = _DeleteStubCalibre(db).delete("no-such-uuid")
            self.assertFalse(result["ok"])
            self.assertEqual(result["reason"], "item not found")

    def test_delete_calibreweb_failure_is_not_ok(self):
        with tempfile.TemporaryDirectory() as lib:
            db = os.path.join(lib, "metadata.db")
            _make_db(db)
            result = _DeleteStubCalibre(db, succeed=False).delete("u-1")
            self.assertFalse(result["ok"])


if __name__ == "__main__":
    unittest.main()
