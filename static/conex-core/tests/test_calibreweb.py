import json
import os
import tempfile
import threading
import unittest
import urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer

from conex_core.adapters.calibreweb import (
    INGEST_ABSENT,
    INGEST_FAILED,
    INGEST_OK,
    INGEST_REFUSED,
    CalibreWebClient,
    _ConcatStream,
    _multipart_frame,
    book_id_from_upload,
    ingest_result,
    safe_upload_name,
)


class UploadAnswerTest(unittest.TestCase):
    def test_book_id_from_the_location(self):
        self.assertEqual(book_id_from_upload(b'{"location": "/admin/book/12"}'), 12)
        self.assertEqual(book_id_from_upload(b'{"location": "/books/book/7"}'), 7)

    def test_a_refusal_has_no_book_id(self):
        # Calibre-Web answers a refused upload with HTTP 200 and the index location.
        for body in (b'{"location": "/"}', b'{"location": "/books/"}', b"<html>", b"[]",
                     b'{"location": 5}'):
            self.assertIsNone(book_id_from_upload(body), body)


class IngestAnswerTest(unittest.TestCase):
    def test_only_a_json_book_id_is_a_success(self):
        self.assertEqual(ingest_result(200, b'{"book_id": 5}').book_id, 5)
        self.assertEqual(ingest_result(200, b'{"book_id": 5}').status, INGEST_OK)
        for body in (b"<html>login</html>", b'{"book_id": true}', b'{"book_id": "5"}',
                     b'{"book_id": 0}', b"{}"):
            self.assertEqual(ingest_result(200, body).status, INGEST_FAILED, body)

    def test_refusal_absent_and_server_error(self):
        refused = ingest_result(415, b'{"error": "file type is not allowed"}')
        self.assertEqual((refused.status, refused.detail), (INGEST_REFUSED, "file type is not allowed"))
        # A 4xx page from Calibre-Web itself is not the route's refusal: the bytes stay.
        self.assertEqual(ingest_result(403, b"<html>Forbidden</html>").status, INGEST_FAILED)
        self.assertEqual(ingest_result(400, b"<p>The CSRF token is missing.</p>").status, INGEST_FAILED)
        self.assertEqual(ingest_result(404, b"<html>Not found</html>").status, INGEST_ABSENT)
        self.assertEqual(ingest_result(500, b'{"error": "database error"}').status, INGEST_FAILED)
        self.assertEqual(ingest_result(502, b"").status, INGEST_FAILED)


class _FakeCalibreWeb(BaseHTTPRequestHandler):
    answer = (200, b'{"book_id": 9}')
    seen = []

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        _FakeCalibreWeb.seen.append((self.path, urllib.parse.parse_qs(self.rfile.read(length).decode())))
        status, body = _FakeCalibreWeb.answer
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


class IngestCallTest(unittest.TestCase):
    def setUp(self):
        _FakeCalibreWeb.seen = []
        self.server = HTTPServer(("127.0.0.1", 0), _FakeCalibreWeb)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.client = CalibreWebClient(f"http://127.0.0.1:{self.server.server_port}", "u", "p")
        self.client._csrf = "tok"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def test_posts_the_form_with_the_csrf_token(self):
        _FakeCalibreWeb.answer = (200, b'{"book_id": 9}')
        result = self.client.ingest("/library/.conex-partial/calibre/u/a b.mp4", sha256="a" * 64,
                                    cover="/library/.conex-partial/calibre/u/cover.jpg")
        self.assertEqual((result.status, result.book_id), (INGEST_OK, 9))
        path, form = _FakeCalibreWeb.seen[0]
        self.assertEqual(path, "/k2go/ingest")
        self.assertEqual(form["csrf_token"], ["tok"])
        self.assertEqual(form["path"], ["/library/.conex-partial/calibre/u/a b.mp4"])
        self.assertEqual(form["sha256"], ["a" * 64])
        self.assertNotIn("book_id", form)

    def test_extra_format_and_an_http_error_answer(self):
        _FakeCalibreWeb.answer = (409, json.dumps({"error": "the book already has this format"}).encode())
        result = self.client.ingest("/x/a.pdf", book_id=9)
        self.assertEqual((result.status, result.detail),
                         (INGEST_REFUSED, "the book already has this format"))
        self.assertEqual(_FakeCalibreWeb.seen[0][1]["book_id"], ["9"])
        self.assertNotIn("sha256", _FakeCalibreWeb.seen[0][1])

    def test_unreachable_calibre_web_is_a_retryable_failure(self):
        client = CalibreWebClient("http://127.0.0.1:9", "u", "p", timeout=2)
        self.assertEqual(client.ingest("/x/a.pdf").status, INGEST_FAILED)


class SafeUploadNameTest(unittest.TestCase):
    def test_strips_crlf_and_quotes_and_path(self):
        self.assertEqual(safe_upload_name('a"b.epub'), "ab.epub")
        self.assertEqual(safe_upload_name("evil\r\nContent-Disposition: x.epub"), "evilContent-Disposition: x.epub")
        self.assertEqual(safe_upload_name("../../etc/passwd"), "passwd")
        self.assertEqual(safe_upload_name('\r\n"'), "upload.bin")

    def test_header_cannot_be_injected(self):
        name = safe_upload_name('x"\r\nX-Injected: 1')
        self.assertNotIn("\r", name)
        self.assertNotIn("\n", name)
        self.assertNotIn('"', name)


class ConcatStreamTest(unittest.TestCase):
    def test_reads_prefix_file_suffix_in_order(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "f.bin")
            file_bytes = os.urandom(3 * 1024 * 1024 + 11)  # spans several reads
            with open(path, "wb") as f:
                f.write(file_bytes)
            prefix, suffix = b"PREFIX---", b"---SUFFIX"
            stream = _ConcatStream(prefix, path, suffix)
            try:
                got = stream.read()  # RawIOBase.read() drains via readinto
            finally:
                stream.close()
            self.assertEqual(got, prefix + file_bytes + suffix)

    def test_declared_length_matches_bytes(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "f.bin")
            with open(path, "wb") as f:
                f.write(b"12345")
            prefix, suffix = _multipart_frame("B", {"csrf_token": "t"}, "btn-upload", "x.epub")
            length = len(prefix) + os.path.getsize(path) + len(suffix)
            stream = _ConcatStream(prefix, path, suffix)
            try:
                self.assertEqual(len(stream.read()), length)
            finally:
                stream.close()


if __name__ == "__main__":
    unittest.main()
