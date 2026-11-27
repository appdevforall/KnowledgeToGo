"""Calibre adapter (read side).

Calibre-Web is not a book store: one record can be any media (epub, pdf, image, video,
audio) and can carry several formats, so there is no ISBN key. Identity is split:
- localRef = books.uuid: the box's own handle to this exact item, authoritative-local,
  generated once by Calibre when the item is added (for export / delete).
- dedup = a SOFT, advisory key from metadata Calibre already has (zero compute): normalized
  title + authors + formats + byte-size, plus an external identifier when present. idKind is
  soft: "you may already have this", never an automatic skip or delete.

The adapter reads metadata.db in readonly (the sockets/books.query.ts pattern). The schema
(books.uuid, data.format / data.uncompressed_size, identifiers) is confirmed on the box.

Share (K2GO-577 rsync): the sender serves the book's content files and its cover in place. The
receiver pulls them ONE time into <partial>/calibre/<uuid>/ (the library volume), then adds the
book to metadata.db itself and renames the files into the book dir (calibre_library.py, option
a1: a PROPOSED amendment of the "the app owns its storage" rule, see ADR-content-exchange). The
sha256 identifier, when the book has one, travels in the manifest ``integrity`` and the receiver
stores it as is: it does not hash again (rsync verifies the whole file).
"""

from __future__ import annotations

import errno
import os
import re
import shutil
import sqlite3
import tarfile
import tempfile
from typing import List, Optional

from ..export import resolve_within, tar_stream
from ..importing import safe_extract_tar, volume_nearly_full
from ..model import ABSENT, SAME_VERSION, SOFT, Dedup, Identity, ManifestItem, normalize_text
from ..ports import ContentAdapter, ExportPlan, ExportStream, ShareFiles
from ..rsync_share import clean_path, tree_bytes
from ..watchdog import CANCELLED
from .calibre_library import AddedBook, LibraryError, add_book, title_regex
from .calibreweb import UPLOAD_MAX_BYTES, CalibreWebClient, resolve_calibre_credentials

#: A Calibre book uuid, the name of the pull dir. Calibre writes uuid4 strings.
_UUID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9-]{0,63}$")
_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
_COVER = "cover.jpg"
_TOO_LARGE = "{name} is {size} bytes: too large for Calibre-Web /upload (limit {limit} bytes); {why}"
_WHY_LAYOUT = "this library's metadata.db layout is unknown, so the book cannot be added directly"

# One row per book, with its authors, formats, total byte-size and one external id if any.
_BOOKS_SQL = """
SELECT b.uuid,
       b.title,
       (SELECT GROUP_CONCAT(a.name, ' & ')
          FROM authors a
          JOIN books_authors_link bal ON bal.author = a.id
         WHERE bal.book = b.id)                                   AS authors,
       (SELECT GROUP_CONCAT(d.format, ',') FROM data d WHERE d.book = b.id) AS formats,
       (SELECT COALESCE(SUM(d.uncompressed_size), 0) FROM data d WHERE d.book = b.id) AS bytes,
       (SELECT i.val FROM identifiers i WHERE i.book = b.id ORDER BY i.type LIMIT 1) AS ext_id,
       (SELECT i.val FROM identifiers i WHERE i.book = b.id AND i.type = 'sha256' LIMIT 1) AS sha256
FROM books b
{where}
ORDER BY b.sort
"""


def sha256_of(entry: dict) -> Optional[str]:
    """The sha256 the sender's manifest carries for this item, or None. Pure."""
    integrity = entry.get("integrity") if isinstance(entry, dict) else None
    value = integrity.get("sha256") if isinstance(integrity, dict) else None
    value = value.lower() if isinstance(value, str) else ""
    return value if _SHA256_RE.match(value) else None


def build_book_item(
    uuid: str, title: Optional[str], authors: Optional[str],
    formats: Optional[str], size_bytes: int, ext_id: Optional[str],
    sha256: Optional[str] = None,
) -> ManifestItem:
    """Build the manifest item for one Calibre record. Pure."""
    formats_list = sorted(f for f in (formats or "").split(",") if f)
    line = {
        "title": normalize_text(title or ""),
        "authors": normalize_text(authors or ""),
        "formats": formats_list,
        "bytes": size_bytes,
    }
    return ManifestItem(
        app="calibre",
        kind="book",
        title=title or uuid,
        bytes=size_bytes,
        identity=Identity(
            local_ref=uuid,
            # build carries a stronger hint (an external id) when Calibre has one; the key
            # stays soft either way, because arbitrary media has no authoritative cross-box id.
            dedup=Dedup(line=line, build=ext_id or None, version=None, id_kind=SOFT),
        ),
        integrity=({"sha256": sha256.lower()}
                   if isinstance(sha256, str) and _SHA256_RE.match(sha256.lower()) else None),
    )


def _content_files(book_dir: str, formats: set) -> List[str]:
    """The book's content files to upload. When the manifest lists formats, pick files with
    those extensions; otherwise take every file except the Calibre sidecars (cover, opf)."""
    out: List[str] = []
    try:
        names = sorted(os.listdir(book_dir))
    except OSError:
        return out
    for name in names:
        full = os.path.join(book_dir, name)
        if not os.path.isfile(full):
            continue
        ext = os.path.splitext(name)[1].lstrip(".").lower()
        if name.lower() == "metadata.opf" or name.lower().startswith("cover."):
            continue  # a sidecar, also for a JPG book (Calibre names the content "<title> - <author>.jpg")
        if not formats or ext in formats:
            out.append(full)
    return out


def _formats(entry: dict) -> set:
    """The lowercase formats the manifest entry lists (its soft dedup line). Pure."""
    try:
        listed = entry["identity"]["dedup"]["line"]["formats"] or []
    except (KeyError, TypeError):
        return set()
    return {f.lower() for f in listed if isinstance(f, str)}


def _title(entry: dict, files: List[str]) -> str:
    """The sender's book title from the manifest, else the first file's stem. Pure."""
    title = entry.get("title") if isinstance(entry.get("title"), str) else ""
    return title.strip() or os.path.splitext(os.path.basename(files[0]))[0]


def _pulled_files(work: str, formats: set):
    """(content files, cover or None, author) under a pull dir: the files are under
    <Author>/<Title (id)>/ as on the sender, so the first dir is the sender's author dir. Same
    selection as _content_files, and one file per format (a Calibre book has one per format)."""
    by_ext = {}
    cover = None
    author = None
    for dirpath, dirs, names in os.walk(work):
        dirs.sort()
        for name in sorted(names):
            full = os.path.join(dirpath, name)
            if name.lower() == _COVER:
                cover = cover or full
                continue
            ext = os.path.splitext(name)[1].lstrip(".").lower()
            if name.lower() == "metadata.opf" or name.lower().startswith("cover.") or not ext:
                continue
            if (not formats or ext in formats) and ext not in by_ext:
                by_ext[ext] = full
                parts = os.path.relpath(dirpath, work).split(os.sep)
                if author is None and len(parts) == 2:
                    author = parts[0]
    return sorted(by_ext.values()), cover, author


class CalibreAdapter(ContentAdapter):
    app = "calibre"
    id_kind = SOFT  # arbitrary media has no authoritative cross-box id; verdicts are advisory

    def __init__(
        self, db_path: str,
        calibre_url: str = "http://127.0.0.1:8083",
        credentials_file: str = "/library/dashboard/credentials.json",
        staging_dir: str = "/library/.conex-staging",
    ):
        self._db = db_path
        # The Calibre library root is the directory that holds metadata.db; each book's
        # files live under <root>/<books.path>/.
        self._lib_root = os.path.dirname(db_path)
        self._url = calibre_url
        self._credentials_file = credentials_file
        self._staging_dir = staging_dir

    def is_installed(self) -> bool:
        return os.path.exists(self._db)

    def check(self, dedup: dict) -> str:
        # Soft: there is no authoritative cross-box id for arbitrary media, so the verdict is
        # advisory. Match on the normalized title + authors of the soft key; present -> "you
        # may already have this" (SAME_VERSION), else ABSENT. Never an automatic skip.
        line = dedup.get("line") or {}
        title, authors = line.get("title"), line.get("authors")
        for item in self.list():
            local = item.identity.dedup.line
            if local.get("title") == title and local.get("authors") == authors:
                return SAME_VERSION
        return ABSENT

    def import_item(self, entry: dict, payload_path: str, should_cancel=None,
                    on_progress=None) -> dict:
        # The HTTP-fetch path, for a sender with no rsync module (an older core). The import
        # long op passes should_cancel / on_progress for a supervised CLI; Calibre's import is
        # short and in-process, so it ignores both and runs to completion.
        # The payload is the tar of the book's own directory. Extract it safely (the staging dir
        # is on the library volume), then add it as ONE book like a pull (no size limit).
        # Soft identity: a re-import can create a duplicate record, so the front checks first.
        if not os.path.isfile(payload_path):
            return {"ok": False, "reason": "payload not found"}
        formats = _formats(entry)
        os.makedirs(self._staging_dir, exist_ok=True)
        work = tempfile.mkdtemp(prefix="cximport-", dir=self._staging_dir)
        try:
            try:
                safe_extract_tar(payload_path, work)
            except (ValueError, tarfile.TarError) as exc:
                return {"ok": False, "reason": f"bad archive: {exc}"}
            except OSError as exc:
                # A real ENOSPC or IO error during extraction. No free-space preflight runs (the
                # box runs under proot, whose statvfs under-reports free space), so fail cleanly
                # here instead of letting the error crash the request. ENOSPC gets a structural
                # code so the front stops the run with a space message, not a per-item retry.
                failure = {"ok": False, "reason": f"extract failed: {exc}"}
                if exc.errno == errno.ENOSPC:
                    failure["code"] = "no_space"
                return failure
            # The tar holds "<uuid>/<files>": no author dir, so the author is Unknown.
            files, cover, author = _pulled_files(work, formats)
            if not files:
                return {"ok": False, "reason": "no book files in archive"}
            result = self._add(files, cover, _title(entry, files), author, sha256_of(entry))
            result.pop("drop", None)
            return result
        finally:
            shutil.rmtree(work, ignore_errors=True)

    def _add(self, files: List[str], cover: Optional[str], title: str, author: Optional[str],
             sha256: Optional[str]) -> dict:
        """Add the files as ONE book (direct add, any size). Only when this library's layout is
        unknown does a file go through /upload, and then the /upload size limit applies: that
        limit is a technical route switch, never a policy block. ``drop`` in a failure: a retry
        fails the same way, so the bytes can go."""
        try:
            added = self._add_to_library(files, cover, title, author, sha256)
        except LibraryError as exc:
            if exc.unsupported:
                return self._upload_result(files, _WHY_LAYOUT)
            return {"ok": False, "reason": str(exc)}  # e.g. a lock that did not clear: retry
        return {"ok": True, "app": "calibre", "localRef": added.uuid, "bookId": added.book_id}

    def _upload_result(self, files: List[str], why: str) -> dict:
        """Upload each file through /upload (one book per file, as before the pull path) and
        report the RECEIVER's book. A file over UPLOAD_MAX_BYTES is refused before any upload
        (``drop``: a retry fails the same way); ``why`` says why /upload is the only way."""
        for path in files:
            size = os.path.getsize(path)
            if size > UPLOAD_MAX_BYTES:
                return {"ok": False, "drop": True, "reason": _TOO_LARGE.format(
                    name=os.path.basename(path), size=size, limit=UPLOAD_MAX_BYTES, why=why)}
        book_ids = self._upload_files(files)
        if not book_ids:
            return {"ok": False, "reason": "calibre upload failed or was refused"}
        return {"ok": True, "app": "calibre", "localRef": self._book_uuid(book_ids[0]),
                "bookId": book_ids[0], "uploaded": len(book_ids)}

    def _upload_files(self, files: List[str]) -> List[int]:
        """Log into Calibre-Web and upload each file. A seam, so a test need not run a live
        Calibre-Web. Returns the ids of the books it added; a refused file adds none."""
        client = self._client()
        if client is None:
            return []
        book_ids = []
        for path in files:
            book_id = client.upload(path, os.path.basename(path))
            if book_id is not None:
                book_ids.append(book_id)
        return book_ids

    def _client(self) -> Optional[CalibreWebClient]:
        """A logged-in Calibre-Web client, or None when the login fails."""
        user, password = resolve_calibre_credentials(self._credentials_file)
        client = CalibreWebClient(self._url, user, password)
        return client if client.login() else None

    # ---- share over rsync (K2GO-577) ----

    def share_files(self, local_ref: str) -> Optional[ShareFiles]:
        # The book's content files and its cover, in place, relative to the library root (the
        # rsyncd.conf path must not hold a ']', a book dir can). A name the daemon filter cannot
        # hold sends the whole item over the HTTP fetch.
        book_dir = self._export_dir(local_ref)
        item = self.get(local_ref)
        if book_dir is None or item is None:
            return None
        names = [os.path.basename(p) for p in
                 _content_files(book_dir, {f.lower() for f in item.identity.dedup.line["formats"]})]
        if not names:
            return None
        if os.path.isfile(os.path.join(book_dir, _COVER)):
            names.append(_COVER)
        root = os.path.realpath(self._lib_root)  # book_dir is a real path (resolve_within)
        rel_dir = os.path.relpath(book_dir, root).replace(os.sep, "/")
        files = [f"{rel_dir}/{name}" for name in names]
        if not all(clean_path(f) and "\\" not in f for f in files):
            return None
        return ShareFiles(root=root, files=files)

    def pull_item(self, entry: dict, source: dict, partial_dir: str, puller,
                  should_cancel=None, on_progress=None) -> dict:
        # Pull the book's files ONE time into their own dir on the library volume, then add the
        # book to metadata.db and rename them into the book dir (no /upload, no temp copy). The
        # dir is kept on a transfer drop and on an add error, so a Retry sends nothing again.
        uuid = (entry.get("identity") or {}).get("localRef", "")
        if not _UUID_RE.match(uuid or ""):
            return {"ok": False, "reason": "invalid localRef"}
        work = os.path.join(partial_dir, "calibre", uuid)
        result = puller.pull_dir(source, work, should_cancel=should_cancel,
                                 on_progress=on_progress)
        if result.state == CANCELLED:
            return {"ok": False, "reason": "import cancelled"}
        if not result.ok:
            failure = {"ok": False, "reason": f"transfer {result.detail}"}
            if volume_nearly_full(work):
                failure["code"] = "no_space"
            return failure
        files, cover, author = _pulled_files(work, _formats(entry))
        if not files:
            shutil.rmtree(work, ignore_errors=True)
            return {"ok": False, "reason": "no book files in the share"}
        outcome = self._add(files, cover, _title(entry, files), author, sha256_of(entry))
        if outcome.get("ok") or outcome.pop("drop", False):
            shutil.rmtree(work, ignore_errors=True)
        return outcome  # any other failure keeps the bytes for a Retry

    def _add_to_library(self, files: List[str], cover: Optional[str], title: str,
                        author: Optional[str], sha256: Optional[str]) -> AddedBook:
        """Add the pulled files as ONE book in metadata.db and move them into its dir. A seam, so
        a test can fake a library. The title-sort rule comes from Calibre-Web's own app.db."""
        regex = title_regex(os.path.join(self._lib_root, "config", "app.db"))
        return add_book(self._db, self._lib_root, files, cover, title, author or "Unknown",
                        sha256, regex)

    def discard_pull(self, entry: dict, partial_dir: str) -> dict:
        # The pull dir is the only thing a given-up Calibre pull leaves behind.
        uuid = (entry.get("identity") or {}).get("localRef", "")
        if not _UUID_RE.match(uuid or ""):
            return {"ok": False, "reason": "invalid localRef"}
        work = os.path.join(partial_dir, "calibre", uuid)
        freed = tree_bytes(work)
        shutil.rmtree(work, ignore_errors=True)
        return {"ok": True, "freedBytes": freed}

    def _book_uuid(self, book_id: int) -> Optional[str]:
        """The books.uuid of a library id, from metadata.db (the adapter's localRef). None if
        it cannot be read."""
        try:
            con = sqlite3.connect(f"file:{self._db}?mode=ro", uri=True)
        except sqlite3.Error:
            return None
        try:
            row = con.execute("SELECT uuid FROM books WHERE id = ?", (book_id,)).fetchone()
        except sqlite3.Error:
            return None
        finally:
            con.close()
        return row[0] if row and row[0] else None

    def delete(self, local_ref: str) -> dict:
        # calibredb is absent, so delete through Calibre-Web's own remove (POST /delete/{id}),
        # which drops the book row plus its FK rows and files. Its delete keys on the integer
        # library id, so resolve it from the uuid first. A book is self-contained (no shared
        # files), so freedBytes is the item's KNOWN size (already summed from data, like Kiwix
        # uses the file size): no need for a racy free-space delta.
        item = self.get(local_ref)
        book_id = self._book_id(local_ref)
        if item is None or book_id is None:
            return {"ok": False, "reason": "item not found"}
        if not self._remove_book(book_id):
            return {"ok": False, "reason": "calibre delete failed"}
        return {"ok": True, "app": "calibre", "localRef": local_ref, "freedBytes": item.bytes}

    def _book_id(self, uuid: str) -> Optional[int]:
        """The integer books.id for a book uuid, from metadata.db. None if absent. Calibre-Web
        delete keys on this id, not the uuid."""
        if not uuid or not os.path.exists(self._db):
            return None
        try:
            con = sqlite3.connect(f"file:{self._db}?mode=ro", uri=True)
        except sqlite3.Error:
            return None
        try:
            row = con.execute("SELECT id FROM books WHERE uuid = ?", (uuid,)).fetchone()
        except sqlite3.Error:
            return None
        finally:
            con.close()
        return int(row[0]) if row and row[0] is not None else None

    def _remove_book(self, book_id: int) -> bool:
        """Log into Calibre-Web and remove one book. A seam, like _upload_files, so a test need
        not run a live Calibre-Web. Returns True on success."""
        user, password = resolve_calibre_credentials(self._credentials_file)
        client = CalibreWebClient(self._url, user, password)
        if not client.login():
            return False
        return client.remove(book_id)

    def _book_path(self, uuid: str) -> Optional[str]:
        """The relative on-disk directory for a book uuid, from metadata.db. None if absent."""
        if not uuid or not os.path.exists(self._db):
            return None
        try:
            con = sqlite3.connect(f"file:{self._db}?mode=ro", uri=True)
        except sqlite3.Error:
            return None
        try:
            row = con.execute("SELECT path FROM books WHERE uuid = ?", (uuid,)).fetchone()
        except sqlite3.Error:
            return None
        finally:
            con.close()
        return row[0] if row and row[0] else None

    def prepare_export(self, local_ref: str) -> Optional[ExportPlan]:
        # A book's directory streams directly as a tar, so nothing is staged. total_bytes is
        # the item's summed data size (the tar also carries the cover / opf sidecars, so the
        # stream is a little larger; total_bytes is the progress denominator, not exact).
        book_dir = self._export_dir(local_ref)
        if book_dir is None:
            return None
        item = self.get(local_ref)
        return ExportPlan(
            stages=False,
            total_bytes=item.bytes if item else 0,
            filename=f"{local_ref}.tar",
            content_type="application/x-tar",
        )

    def open_fetch(self, local_ref: str, staged_dir: Optional[str] = None) -> Optional[ExportStream]:
        # Direct app: staged_dir is unused. Re-resolve at fetch time.
        book_dir = self._export_dir(local_ref)
        if book_dir is None:
            return None
        return ExportStream(
            filename=f"{local_ref}.tar",
            content_type="application/x-tar",
            chunks=tar_stream(book_dir, arcname=local_ref),
        )

    def _export_dir(self, local_ref: str) -> Optional[str]:
        # books.path comes from the DB, so a containment guard keeps a crafted path from
        # escaping the library root.
        rel = self._book_path(local_ref)
        if rel is None:
            return None
        book_dir = resolve_within(self._lib_root, rel)
        if book_dir is None or not os.path.isdir(book_dir):
            return None
        return book_dir

    def _query(self, only_uuid: Optional[str]) -> List[ManifestItem]:
        if not os.path.exists(self._db):
            return []
        sql = _BOOKS_SQL.format(where="WHERE b.uuid = ?" if only_uuid else "")
        params = (only_uuid,) if only_uuid else ()
        try:
            con = sqlite3.connect(f"file:{self._db}?mode=ro", uri=True)
        except sqlite3.Error:
            return []
        try:
            rows = con.execute(sql, params).fetchall()
        except sqlite3.Error:
            return []
        finally:
            con.close()
        return [build_book_item(r[0], r[1], r[2], r[3], r[4], r[5], r[6]) for r in rows]

    def list(self) -> List[ManifestItem]:
        return self._query(None)

    def get(self, local_ref: str) -> Optional[ManifestItem]:
        # localRef is a books.uuid used only as a bound SQL parameter (never a path), so a
        # single scoped query is enough; no path-containment guard applies here.
        if not local_ref:
            return None
        items = self._query(local_ref)
        return items[0] if items else None
