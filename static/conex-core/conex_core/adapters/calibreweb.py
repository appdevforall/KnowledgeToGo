"""Calibre-Web HTTP access (add a book), isolated from the adapter.

calibredb is not installed on the box, so a book is added through Calibre-Web itself, which
keeps it the one owner of its library. Log in for a session + CSRF token, then one of:
- POST /k2go/ingest {path}: the K2Go local-ingest route (overlay on the iiab fork,
  tools/upstream-patches/overlays/roles/calibre-web/files/k2go/). Calibre-Web MOVES a file that
  is already in its incoming dir into the library: 1x the size on disk, no RAM copy.
- POST /upload as multipart (field "btn-upload"), as dash-node does (sockets/books.exec.ts).
  Calibre-Web on Tornado holds the whole body in RAM and writes two temp copies, so this path
  takes only files up to UPLOAD_MAX_BYTES.

Credentials come from the same store dash-node uses: the env override first, then the
operator's credentials.json, then the Ansible factory default. This module never prints a
credential value.
"""

from __future__ import annotations

import http.cookiejar
import io
import json
import os
import re
import urllib.error
import urllib.parse
import urllib.request
import uuid as _uuid
from dataclasses import dataclass
from typing import Optional, Tuple

_CSRF_RE = re.compile(r'name="csrf_token"[^>]*value="([^"]+)"')
_UPLOAD_BLOCK = 1024 * 1024
#: The largest file sent to /upload: a technical route switch, not a size policy (a book is
#: normally added by the local-ingest route). Calibre-Web on Tornado holds about 4x the file in
#: RAM: on a 32-bit phone a 60 MiB upload gave a 256 MiB RSS peak.
UPLOAD_MAX_BYTES = 64 * 1024 * 1024
#: The local ingest renames the file, but a video with no cover runs ffmpeg for one frame.
INGEST_TIMEOUT_SECONDS = 600
#: /upload answers {"location": ".../admin/book/<id>"} (edit role) or ".../book/<id>" on success,
#: and the index location on a refusal, both with HTTP 200.
_BOOK_LOCATION_RE = re.compile(r"/book/(\d+)/?$")

#: IngestResult.status values.
INGEST_OK = "ok"
INGEST_ABSENT = "absent"    # this Calibre-Web has no local-ingest route (no K2Go overlay)
INGEST_REFUSED = "refused"  # the route said no (4xx): the same request fails again
INGEST_FAILED = "failed"    # a server or network error: a retry can work


@dataclass(frozen=True)
class IngestResult:
    status: str
    book_id: Optional[int] = None
    detail: str = ""


def book_id_from_upload(body: bytes) -> Optional[int]:
    """The new book id from an /upload answer, or None for a refusal (the index location)."""
    try:
        location = json.loads(body.decode("utf-8", "replace")).get("location", "")
    except (ValueError, AttributeError):
        return None
    match = _BOOK_LOCATION_RE.search(location) if isinstance(location, str) else None
    return int(match.group(1)) if match else None


def _json_object(body: bytes) -> Optional[dict]:
    try:
        value = json.loads(body.decode("utf-8", "replace"))
    except ValueError:
        return None
    return value if isinstance(value, dict) else None


def ingest_result(status: int, body: bytes) -> IngestResult:
    """Read one answer of POST /k2go/ingest. Pure. Only a JSON {book_id} is a success: a 2xx
    with any other body (the login page after a redirect) is not."""
    data = _json_object(body)
    if 200 <= status < 300:
        book_id = data.get("book_id") if data else None
        if isinstance(book_id, int) and not isinstance(book_id, bool) and book_id > 0:
            return IngestResult(INGEST_OK, book_id)
        return IngestResult(INGEST_FAILED, detail="unexpected answer from Calibre-Web")
    error = str(data.get("error", "")) if data else ""
    if data is None and status in (404, 405):
        # Calibre-Web's own error page: the route is not there. The route answers JSON.
        return IngestResult(INGEST_ABSENT, detail="Calibre-Web has no local ingest")
    if error and 400 <= status < 500:
        # Only the route's own refusal is final. A 4xx page from Calibre-Web itself (CSRF 400,
        # no upload role 403) is a setup problem: keep the pulled bytes for a retry.
        return IngestResult(INGEST_REFUSED, detail=error)
    return IngestResult(INGEST_FAILED, detail=error or f"HTTP {status}")


def resolve_calibre_credentials(credentials_file: str) -> Tuple[str, str]:
    """(username, password) for Calibre-Web: env K2GO_CALIBRE_USER / _PASS, else the calibre
    entry in credentials_file, else the Ansible default Admin / changeme."""
    env_user = os.environ.get("K2GO_CALIBRE_USER")
    env_pass = os.environ.get("K2GO_CALIBRE_PASS")
    if env_user and env_pass:
        return env_user, env_pass
    try:
        with open(credentials_file, encoding="utf-8") as handle:
            entry = (json.load(handle) or {}).get("calibre") or {}
        if entry.get("username") and entry.get("password"):
            return entry["username"], entry["password"]
    except (OSError, ValueError):
        pass
    return "Admin", "changeme"


def safe_upload_name(name: str) -> str:
    """A filename safe to place in a multipart Content-Disposition header. The name comes
    from an untrusted archive member, so CR / LF (which would inject headers) and double
    quotes (which would break the quoted value) are stripped. Never empty."""
    cleaned = name.replace("\r", "").replace("\n", "").replace('"', "").strip()
    cleaned = os.path.basename(cleaned)
    return cleaned or "upload.bin"


class _ConcatStream(io.RawIOBase):
    """A read-only stream of prefix bytes, then a file's bytes, then suffix bytes. Lets the
    multipart body be sent without reading the (possibly multi-gigabyte) file into memory."""

    def __init__(self, prefix: bytes, file_path: str, suffix: bytes):
        self._pre = io.BytesIO(prefix)
        self._file = open(file_path, "rb")
        self._suf = io.BytesIO(suffix)
        self._stage = 0  # 0 prefix, 1 file, 2 suffix, 3 done

    def readable(self) -> bool:
        return True

    def readinto(self, buffer) -> int:
        sources = (self._pre, self._file, self._suf)
        while self._stage < 3:
            got = sources[self._stage].readinto(buffer)
            if got:
                return got
            self._stage += 1
        return 0

    def close(self) -> None:
        try:
            self._file.close()
        finally:
            super().close()


def _multipart_frame(boundary: str, fields: dict, file_field: str, filename: str) -> Tuple[bytes, bytes]:
    sep = f"--{boundary}\r\n"
    head = ""
    for name, value in fields.items():
        head += sep + f'Content-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'
    head += sep + f'Content-Disposition: form-data; name="{file_field}"; filename="{filename}"\r\n'
    head += "Content-Type: application/octet-stream\r\n\r\n"
    return head.encode("utf-8"), f"\r\n--{boundary}--\r\n".encode("utf-8")


class CalibreWebClient:
    """A minimal Calibre-Web client: log in, then upload book files."""

    def __init__(self, base_url: str, username: str, password: str, timeout: int = 60):
        self._base = base_url.rstrip("/")
        self._user = username
        self._pass = password
        self._timeout = timeout
        self._csrf = ""
        self._jar = http.cookiejar.CookieJar()
        self._opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self._jar))

    def login(self) -> bool:
        """Establish a session and confirm it actually authenticated. Calibre-Web re-serves
        the login form with 200 on bad credentials, so a 2xx alone is not success."""
        page = self._opener.open(f"{self._base}/login", timeout=self._timeout).read().decode("utf-8", "replace")
        match = _CSRF_RE.search(page)
        if not match:
            return False
        self._csrf = match.group(1)
        form = urllib.parse.urlencode({
            "csrf_token": self._csrf,
            "username": self._user,
            "password": self._pass,
            "remember_me": "on",
        }).encode("utf-8")
        req = urllib.request.Request(
            f"{self._base}/login", data=form,
            headers={"Content-Type": "application/x-www-form-urlencoded", "Referer": f"{self._base}/login"},
        )
        try:
            with self._opener.open(req, timeout=self._timeout) as resp:
                final_url = resp.geturl()
                body = resp.read().decode("utf-8", "replace")
        except urllib.error.HTTPError:
            return False
        # A successful login (remember_me=on) sets a remember_token cookie and redirects off
        # /login; a failure re-renders the login form (password field present).
        if any(c.name == "remember_token" for c in self._jar):
            return True
        return not final_url.rstrip("/").endswith("/login") and 'name="password"' not in body

    def ingest(self, path: str, sha256: Optional[str] = None, cover: Optional[str] = None,
               book_id: Optional[int] = None, title: Optional[str] = None,
               authors: Optional[str] = None) -> IngestResult:
        """POST /k2go/ingest: Calibre-Web moves ``path`` (in its incoming dir) into the library,
        as a new book, or as one more format of ``book_id``. ``sha256`` becomes the identifier
        "sha256"; ``cover`` replaces the ffmpeg frame of a video; ``title`` and ``authors``
        replace what Calibre-Web reads from the file (a new book only)."""
        fields = {"csrf_token": self._csrf, "path": path}
        if title:
            fields["title"] = title
        if authors:
            fields["author"] = authors
        if sha256:
            fields["sha256"] = sha256
        if cover:
            fields["cover"] = cover
        if book_id is not None:
            fields["book_id"] = str(book_id)
        req = urllib.request.Request(
            f"{self._base}/k2go/ingest", data=urllib.parse.urlencode(fields).encode("utf-8"),
            headers={
                "Content-Type": "application/x-www-form-urlencoded",
                "Referer": f"{self._base}/",
            },
        )
        try:
            with self._opener.open(req, timeout=max(self._timeout, INGEST_TIMEOUT_SECONDS)) as resp:
                return ingest_result(resp.status, resp.read())
        except urllib.error.HTTPError as exc:
            with exc:
                return ingest_result(exc.code, exc.read())
        except OSError as exc:  # URLError, a timeout, a refused connection
            return IngestResult(INGEST_FAILED, detail=f"Calibre-Web not reachable: {exc}")

    def upload(self, file_path: str, filename: str) -> Optional[int]:
        """POST one book file to /upload as multipart, streaming the file. Returns the new book
        id, or None when Calibre-Web refused it: a refusal also answers HTTP 200, so the status
        alone does not tell."""
        name = safe_upload_name(filename)
        boundary = "----conexcore" + _uuid.uuid4().hex
        prefix, suffix = _multipart_frame(boundary, {"csrf_token": self._csrf}, "btn-upload", name)
        length = len(prefix) + os.path.getsize(file_path) + len(suffix)
        body = _ConcatStream(prefix, file_path, suffix)
        req = urllib.request.Request(
            f"{self._base}/upload", data=body,
            headers={
                "Content-Type": f"multipart/form-data; boundary={boundary}",
                "Content-Length": str(length),
                "Referer": f"{self._base}/",
            },
        )
        try:
            with self._opener.open(req, timeout=self._timeout) as resp:
                return book_id_from_upload(resp.read()) if 200 <= resp.status < 300 else None
        except urllib.error.HTTPError:
            return None
        finally:
            body.close()

    def remove(self, book_id: int) -> bool:
        """POST /delete/{id} to remove a book (calibredb is absent), exactly as dash-node does
        (sockets/books.query.ts removeBook): a logged-in session + CSRF token. ``book_id`` is
        the Calibre-Web library id (integer), not the book uuid. Returns True on a 2xx/redirect.
        Deleting the row also drops its FK rows (data / authors / identifiers) and its files,
        so Calibre-Web stays the one owner of its library."""
        form = urllib.parse.urlencode({"csrf_token": self._csrf}).encode("utf-8")
        req = urllib.request.Request(
            f"{self._base}/delete/{book_id}", data=form,
            headers={
                "Content-Type": "application/x-www-form-urlencoded",
                "Referer": f"{self._base}/",
            },
        )
        try:
            with self._opener.open(req, timeout=self._timeout) as resp:
                return 200 <= resp.status < 400
        except urllib.error.HTTPError as exc:
            return 200 <= exc.code < 400
