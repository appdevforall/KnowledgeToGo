"""The direct add of a book to a Calibre library (option a1): SQL in metadata.db + a rename."""

import os
import sqlite3
import tempfile
import unittest
from unittest import mock

from conex_core.adapters import calibre_library as lib
from conex_core.adapters.calibre_library import (
    DEFAULT_TITLE_REGEX,
    LibraryError,
    add_book,
    author_sort,
    title_regex,
    title_sort,
    valid_filename,
)
from tests.calibre_schema import make_library, rows

SHA = "b" * 64


class PureRulesTest(unittest.TestCase):
    def test_valid_filename_like_calibre_web(self):
        self.assertEqual(valid_filename("A/B: C*?<x>|y.", 96), "A_B_ C_x_,y_")
        self.assertEqual(valid_filename("Class [x1]", 96), "Class [x1]")
        self.assertEqual(valid_filename("a\nb", 96), "ab")
        self.assertEqual(valid_filename("", 96), "Unknown")
        self.assertEqual(valid_filename("\u00e1" * 30, 42), "\u00e1" * 21)  # bytes, not chars

    def test_title_sort_moves_the_article(self):
        self.assertEqual(title_sort("The Hobbit", DEFAULT_TITLE_REGEX), "Hobbit, The")
        self.assertEqual(title_sort("the hobbit", DEFAULT_TITLE_REGEX), "hobbit, the")
        self.assertEqual(title_sort("Class", DEFAULT_TITLE_REGEX), "Class")
        self.assertEqual(title_sort("The X", "("), "The X")  # a broken regex is not an error

    def test_author_sort(self):
        self.assertEqual(author_sort("Teacher One"), "One, Teacher")
        self.assertEqual(author_sort("A B Jr."), "B, A Jr.")
        self.assertEqual(author_sort("Unknown"), "Unknown")
        self.assertEqual(author_sort("One, Teacher"), "One, Teacher")

    def test_title_regex_from_app_db_or_default(self):
        d = tempfile.mkdtemp()
        app = os.path.join(d, "app.db")
        con = sqlite3.connect(app)
        con.execute("CREATE TABLE settings (config_title_regex TEXT)")
        con.execute("INSERT INTO settings VALUES ('^(El|La)\\s+')")
        con.commit()
        con.close()
        self.assertEqual(title_regex(app), "^(El|La)\\s+")
        self.assertEqual(title_regex(os.path.join(d, "none.db")), DEFAULT_TITLE_REGEX)


class AddBookTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.db = os.path.join(self.root, "metadata.db")
        make_library(self.db)
        self.incoming = os.path.join(self.root, ".conex-partial", "calibre", "u1", "T", "B (3)")
        os.makedirs(self.incoming)

    def _file(self, name, data=b"x" * 10):
        path = os.path.join(self.incoming, name)
        with open(path, "wb") as f:
            f.write(data)
        return path

    def test_adds_one_book_with_its_formats_cover_and_sha256_by_rename(self):
        mp4, pdf, cover = self._file("v.mp4", b"v" * 30), self._file("v.pdf"), self._file("cover.jpg")
        inode = os.stat(mp4).st_ino
        added = add_book(self.db, self.root, [mp4, pdf], cover, "The Class [x1]", "Teacher One", SHA)
        book = rows(self.db, "SELECT id, title, sort, author_sort, path, has_cover, uuid FROM books")
        self.assertEqual(len(book), 1)
        book_id, title, sort, a_sort, path, has_cover, uuid = book[0]
        self.assertEqual((added.book_id, added.uuid), (book_id, uuid))
        self.assertEqual((title, sort, a_sort, has_cover), ("The Class [x1]", "Class [x1], The",
                                                            "One, Teacher", 1))
        self.assertEqual(path, f"Teacher One/The Class [x1] ({book_id})")
        self.assertEqual(len(uuid), 36)
        self.assertEqual(sorted(rows(self.db, "SELECT format, uncompressed_size, name FROM data")),
                         [("MP4", 30, "The Class [x1] - Teacher One"),
                          ("PDF", 10, "The Class [x1] - Teacher One")])
        self.assertEqual(rows(self.db, "SELECT type, val FROM identifiers"), [("sha256", SHA)])
        self.assertEqual(rows(self.db, "SELECT name, sort FROM authors"), [("Teacher One", "One, Teacher")])
        book_dir = os.path.join(self.root, "Teacher One", f"The Class [x1] ({book_id})")
        self.assertEqual(sorted(os.listdir(book_dir)), ["The Class [x1] - Teacher One.mp4",
                                                         "The Class [x1] - Teacher One.pdf", "cover.jpg"])
        self.assertEqual(os.stat(os.path.join(book_dir, "The Class [x1] - Teacher One.mp4")).st_ino, inode)
        self.assertFalse(os.path.exists(mp4))

    def test_reuses_an_author_and_needs_no_cover(self):
        add_book(self.db, self.root, [self._file("a.epub")], None, "A", "Teacher One")
        added = add_book(self.db, self.root, [self._file("b.epub")], None, "B", "teacher one")
        self.assertEqual(len(rows(self.db, "SELECT id FROM authors")), 1)
        self.assertEqual(rows(self.db, "SELECT has_cover FROM books WHERE id = ?", added.book_id), [(0,)])
        self.assertEqual(rows(self.db, "SELECT COUNT(*) FROM identifiers"), [(0,)])

    def test_a_failed_move_rolls_back_and_gives_the_files_back(self):
        mp4, pdf = self._file("v.mp4"), self._file("v.pdf")
        real = lib._move
        calls = []

        def flaky(src, dest):
            calls.append(src)
            if len(calls) == 2:
                raise OSError(28, "No space left on device")
            real(src, dest)

        with mock.patch.object(lib, "_move", flaky):
            with self.assertRaises(LibraryError) as ctx:
                add_book(self.db, self.root, [mp4, pdf], None, "T", "A")
        self.assertFalse(ctx.exception.unsupported)
        self.assertTrue(os.path.isfile(mp4) and os.path.isfile(pdf))
        self.assertEqual(rows(self.db, "SELECT COUNT(*) FROM books"), [(0,)])
        self.assertEqual(rows(self.db, "SELECT COUNT(*) FROM authors"), [(0,)])
        self.assertFalse(os.path.exists(os.path.join(self.root, "A")))  # empty dirs removed

    def test_an_unknown_layout_fails_closed_and_touches_nothing(self):
        con = sqlite3.connect(self.db)
        con.execute("ALTER TABLE books RENAME COLUMN has_cover TO cover_flag")
        con.commit()
        con.close()
        mp4 = self._file("v.mp4")
        with self.assertRaises(LibraryError) as ctx:
            add_book(self.db, self.root, [mp4], None, "T", "A")
        self.assertTrue(ctx.exception.unsupported)
        self.assertIn("has_cover", str(ctx.exception))
        self.assertTrue(os.path.isfile(mp4))

    def test_a_trigger_with_an_unknown_function_fails_closed_as_unsupported(self):
        con = sqlite3.connect(self.db)
        con.execute("CREATE TRIGGER extra_trg AFTER INSERT ON books BEGIN "
                    "UPDATE books SET isbn = new_calibre_fn(NEW.title) WHERE id = NEW.id; END")
        con.commit()
        con.close()
        mp4 = self._file("v.mp4")
        with self.assertRaises(LibraryError) as ctx:
            add_book(self.db, self.root, [mp4], None, "T", "A")
        self.assertTrue(ctx.exception.unsupported)
        self.assertTrue(os.path.isfile(mp4))
        self.assertEqual(rows(self.db, "SELECT COUNT(*) FROM books"), [(0,)])

    def test_a_held_write_lock_is_a_retryable_failure(self):
        mp4 = self._file("v.mp4")
        other = sqlite3.connect(self.db, isolation_level=None)
        other.execute("BEGIN IMMEDIATE")  # Calibre-Web in the middle of a write
        try:
            with mock.patch.object(lib, "BUSY_TIMEOUT_SECONDS", 0.2):
                with self.assertRaises(LibraryError) as ctx:
                    add_book(self.db, self.root, [mp4], None, "T", "A")
        finally:
            other.execute("ROLLBACK")
            other.close()
        self.assertFalse(ctx.exception.unsupported)
        self.assertIn("locked", str(ctx.exception))
        self.assertTrue(os.path.isfile(mp4))

    def test_two_files_of_one_format_are_refused(self):
        with self.assertRaises(LibraryError):
            add_book(self.db, self.root, [self._file("a.mp4"), self._file("b.mp4")], None, "T", "A")
        with self.assertRaises(LibraryError):
            add_book(self.db, self.root, [self._file("noext")], None, "T", "A")


if __name__ == "__main__":
    unittest.main()
