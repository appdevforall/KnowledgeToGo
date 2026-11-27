"""Add a book to a Calibre library directly: one SQL transaction in metadata.db plus a rename of
the files into the book dir (option a1, ADR-content-exchange "Proposal: Calibre direct add").

Why not Calibre-Web /upload: on Tornado it holds the whole body in RAM and writes two temp copies,
about 4x the file on disk. Here the file is written once (by rsync, into the library volume) and
only renamed.

What follows Calibre's own rules (metadata.db schema user_version 23, the IIAB default):
- books row: the insert trigger calls title_sort() and uuid4(), so both are registered here;
  title_sort uses Calibre-Web's config_title_regex from its app.db (the one source of that rule).
- path = "<author dir>/<title dir> (<id>)", file = "<title> - <author>.<ext>", names cleaned like
  Calibre-Web's get_valid_filename. Calibre-Web reads books.path and data.name and never rebuilds
  them, so an exact match is not required.
- authors (reused by name), books_authors_link, one data row per format, the sha256 identifier.
- cover.jpg in the book dir and has_cover = 1 when the sender sent a cover.
- No metadata.opf: Calibre-Web does not read it, and the IIAB metadata backup is off.

Safety: the schema is checked first and an unknown layout fails closed (the caller falls back).
BEGIN IMMEDIATE takes the write lock; the busy timeout waits for a Calibre-Web write. The files are
renamed INSIDE the transaction and the commit is last, so an error moves them back and rolls back;
a crash between the renames and the commit leaves files with no row, never a row with no file.
"""

from __future__ import annotations

import errno
import os
import re
import shutil
import sqlite3
import uuid as _uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import List, Optional

#: Calibre-Web's default title-sort rule (cps/config_sql.py), used when its app.db is unreadable.
DEFAULT_TITLE_REGEX = (r"^(A|The|An|Der|Die|Das|Den|Ein|Eine|Einen|Dem|Des|Einem|Eines|Le|La|Les"
                       r"|L'|Un|Une)(\s+|(?<='))")
#: How long a write waits for a Calibre-Web write that holds the lock.
BUSY_TIMEOUT_SECONDS = 30
#: The tables and columns this writer fills. Anything missing = an unknown layout: fail closed.
REQUIRED_COLUMNS = {
    "books": {"id", "title", "sort", "timestamp", "pubdate", "series_index", "author_sort", "path",
              "uuid", "has_cover", "last_modified"},
    "authors": {"id", "name", "sort", "link"},
    "books_authors_link": {"book", "author"},
    "data": {"book", "format", "uncompressed_size", "name"},
    "identifiers": {"book", "type", "val"},
}
_DRIFT = ("no such function", "no such column", "no such table")
_UNSAFE_NAME = re.compile(r"[*+:\\\"/<>?]+")
_SUFFIX = re.compile(r"^((JR|SR)\.?|I{1,3}\.?|IV\.?)$")


class LibraryError(Exception):
    """The book was not added; nothing changed. ``unsupported``: the library layout is unknown, so
    the caller may try another way (Calibre-Web /upload)."""

    def __init__(self, reason: str, unsupported: bool = False):
        super().__init__(reason)
        self.unsupported = unsupported


@dataclass(frozen=True)
class AddedBook:
    book_id: int
    uuid: str


def valid_filename(value: str, chars: int) -> str:
    """A file or dir name, as Calibre-Web's get_valid_filename makes it (no unidecode). Pure."""
    if value[-1:] == ".":
        value = value[:-1] + "_"
    value = value.replace("/", "_").replace(":", "_").replace("\0", "")
    value = _UNSAFE_NAME.sub("_", value)
    value = re.sub(r"[|]+", ",", value)
    value = "".join(c for c in value if ord(c) >= 32 and ord(c) != 127)
    value = value.encode("utf-8")[:chars].decode("utf-8", errors="ignore").strip()
    return value or "Unknown"


def title_sort(title: str, regex: str) -> str:
    """Calibre-Web's title_sort SQL function: a leading article moves to the end. Pure."""
    try:
        match = re.search(regex, title or "", re.IGNORECASE)
    except re.error:
        match = None
    if match:
        prep = match.group(1)
        title = title[len(prep):] + ", " + prep
    return (title or "").strip()


def author_sort(name: str) -> str:
    """Calibre-Web's get_sorted_author: "First Last" -> "Last, First", with Jr/Sr/I-IV kept. Pure."""
    if "," in name:
        return name
    parts = name.split(" ")
    if len(parts) == 1:
        return parts[0]
    if _SUFFIX.match(parts[-1].upper()):
        return parts[-2] + ", " + " ".join(parts[:-2]) + " " + parts[-1]
    return parts[-1] + ", " + " ".join(parts[:-1])


def title_regex(app_db: str) -> str:
    """Calibre-Web's config_title_regex from its app.db, read-only; the default when unreadable."""
    try:
        con = sqlite3.connect(f"file:{app_db}?mode=ro", uri=True)
    except sqlite3.Error:
        return DEFAULT_TITLE_REGEX
    try:
        row = con.execute("SELECT config_title_regex FROM settings LIMIT 1").fetchone()
    except sqlite3.Error:
        row = None
    finally:
        con.close()
    return row[0] if row and row[0] else DEFAULT_TITLE_REGEX


def schema_problem(con: sqlite3.Connection) -> Optional[str]:
    """None when metadata.db has every table and column this writer fills, else the reason."""
    for table, needed in REQUIRED_COLUMNS.items():
        have = {row[1] for row in con.execute(f"PRAGMA table_info({table})")}
        missing = needed - have
        if missing:
            return f"metadata.db {table} lacks {', '.join(sorted(missing))}"
    return None


def _now() -> str:
    # Calibre-Web stores timestamps through SQLAlchemy in this form (UTC).
    return datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S.%f")


def add_book(db_path: str, lib_root: str, files: List[str], cover: Optional[str], title: str,
             author: str, sha256: Optional[str] = None, regex: str = DEFAULT_TITLE_REGEX) -> AddedBook:
    """Add ``files`` (one per format, already on the library volume) as ONE book and MOVE them
    into its dir. Raises LibraryError; on any error nothing is left in metadata.db and the files
    are back where they were."""
    title = (title or "").strip() or "Unknown"
    author = (author or "").strip() or "Unknown"
    exts = [os.path.splitext(f)[1].lstrip(".").lower() for f in files]
    if not files or "" in exts or len(set(exts)) != len(exts):
        raise LibraryError("one file per format, each with an extension")
    try:
        con = sqlite3.connect(db_path, timeout=BUSY_TIMEOUT_SECONDS, isolation_level=None)
    except sqlite3.Error as exc:
        raise LibraryError(f"metadata.db: {exc}") from exc
    moved: List[tuple] = []
    book_dir = None
    try:
        con.create_function("title_sort", 1, lambda t: title_sort(t, regex))
        con.create_function("uuid4", 0, lambda: str(_uuid.uuid4()))
        problem = schema_problem(con)
        if problem:
            raise LibraryError(problem, unsupported=True)
        con.execute("BEGIN IMMEDIATE")
        row = con.execute("SELECT id, sort FROM authors WHERE name = ?", (author,)).fetchone()
        if row:
            author_id, a_sort = row[0], row[1] or author_sort(author)
        else:
            a_sort = author_sort(author)
            author_id = con.execute("INSERT INTO authors (name, sort, link) VALUES (?, ?, '')",
                                    (author, a_sort)).lastrowid
        now = _now()
        book_id = con.execute(
            "INSERT INTO books (title, sort, timestamp, pubdate, series_index, author_sort, path,"
            " has_cover, last_modified) VALUES (?, '', ?, '0101-01-01 00:00:00.000000', 1.0, ?, '',"
            " ?, ?)", (title, now, a_sort, 1 if cover else 0, now)).lastrowid
        rel = (valid_filename(author, 96) + "/" + valid_filename(title, 96) + f" ({book_id})")
        con.execute("UPDATE books SET path = ? WHERE id = ?", (rel, book_id))
        con.execute("INSERT INTO books_authors_link (book, author) VALUES (?, ?)", (book_id, author_id))
        name = valid_filename(title, 42) + " - " + valid_filename(author, 42)
        book_dir = os.path.join(lib_root, *rel.split("/"))
        os.makedirs(book_dir, exist_ok=True)
        for path, ext in zip(files, exts):
            dest = os.path.join(book_dir, f"{name}.{ext}")
            con.execute("INSERT INTO data (book, format, uncompressed_size, name) VALUES (?, ?, ?, ?)",
                        (book_id, ext.upper(), os.path.getsize(path), name))
            _move(path, dest)
            moved.append((path, dest))
        if cover:
            dest = os.path.join(book_dir, "cover.jpg")
            _move(cover, dest)
            moved.append((cover, dest))
        if sha256:
            con.execute("INSERT INTO identifiers (book, type, val) VALUES (?, 'sha256', ?)",
                        (book_id, sha256))
        uuid = con.execute("SELECT uuid FROM books WHERE id = ?", (book_id,)).fetchone()[0]
        con.execute("COMMIT")
        return AddedBook(book_id, uuid)
    except (sqlite3.Error, OSError, LibraryError) as exc:
        try:
            if con.in_transaction:
                con.execute("ROLLBACK")
        except sqlite3.Error:
            pass  # closing the connection rolls back too; the files must still go back
        for src, dest in reversed(moved):
            try:
                _move(dest, src)
            except OSError:
                pass
        if book_dir:
            for empty in (book_dir, os.path.dirname(book_dir)):  # an author dir only when empty
                try:
                    os.rmdir(empty)
                except OSError:
                    break
        if isinstance(exc, LibraryError):
            raise
        # A trigger or a column this writer does not know: the layout, not the moment, is wrong.
        drift = isinstance(exc, sqlite3.OperationalError) and str(exc).startswith(_DRIFT)
        raise LibraryError(f"calibre add failed: {exc}", unsupported=drift) from exc
    finally:
        con.close()


def _move(src: str, dest: str) -> None:
    """A rename; a copy only when the two paths are on different file systems."""
    try:
        os.replace(src, dest)
    except OSError as exc:
        if exc.errno != errno.EXDEV:
            raise
        shutil.move(src, dest)
