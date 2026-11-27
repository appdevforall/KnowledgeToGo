"""The metadata.db tables and triggers the direct add touches, as in the IIAB default library
(roles/calibre-web/files/metadata.db, user_version 23). The insert trigger calls title_sort() and
uuid4(), so a writer that does not register them fails, as on a box."""

import sqlite3

SCHEMA = """
CREATE TABLE authors ( id INTEGER PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE,
    sort TEXT COLLATE NOCASE, link TEXT NOT NULL DEFAULT "", UNIQUE(name));
CREATE TABLE books ( id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL DEFAULT 'Unknown' COLLATE NOCASE, sort TEXT COLLATE NOCASE,
    timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP, pubdate TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    series_index REAL NOT NULL DEFAULT 1.0, author_sort TEXT COLLATE NOCASE,
    isbn TEXT DEFAULT "" COLLATE NOCASE, lccn TEXT DEFAULT "" COLLATE NOCASE,
    path TEXT NOT NULL DEFAULT "", flags INTEGER NOT NULL DEFAULT 1, uuid TEXT,
    has_cover BOOL DEFAULT 0, last_modified TIMESTAMP NOT NULL DEFAULT "2000-01-01 00:00:00+00:00");
CREATE TABLE books_authors_link ( id INTEGER PRIMARY KEY, book INTEGER NOT NULL,
    author INTEGER NOT NULL, UNIQUE(book, author));
CREATE TABLE data ( id INTEGER PRIMARY KEY, book INTEGER NOT NULL,
    format TEXT NOT NULL COLLATE NOCASE, uncompressed_size INTEGER NOT NULL, name TEXT NOT NULL,
    UNIQUE(book, format));
CREATE TABLE identifiers ( id INTEGER PRIMARY KEY, book INTEGER NOT NULL,
    type TEXT NOT NULL DEFAULT "isbn" COLLATE NOCASE, val TEXT NOT NULL COLLATE NOCASE,
    UNIQUE(book, type));
CREATE TRIGGER books_insert_trg AFTER INSERT ON books
    BEGIN UPDATE books SET sort=title_sort(NEW.title),uuid=uuid4() WHERE id=NEW.id; END;
CREATE TRIGGER fkc_data_insert BEFORE INSERT ON data BEGIN
    SELECT CASE WHEN (SELECT id from books WHERE id=NEW.book) IS NULL
    THEN RAISE(ABORT, 'Foreign key violation: book not in books') END; END;
CREATE TRIGGER fkc_insert_books_authors_link BEFORE INSERT ON books_authors_link BEGIN
    SELECT CASE WHEN (SELECT id from books WHERE id=NEW.book) IS NULL
    THEN RAISE(ABORT, 'Foreign key violation: book not in books')
    WHEN (SELECT id from authors WHERE id=NEW.author) IS NULL
    THEN RAISE(ABORT, 'Foreign key violation: author not in authors') END; END;
"""


def make_library(db_path):
    con = sqlite3.connect(db_path)
    con.executescript(SCHEMA)
    con.execute("PRAGMA user_version = 23")
    con.commit()
    con.close()


def rows(db_path, sql, *args):
    con = sqlite3.connect(db_path)
    try:
        return con.execute(sql, args).fetchall()
    finally:
        con.close()
