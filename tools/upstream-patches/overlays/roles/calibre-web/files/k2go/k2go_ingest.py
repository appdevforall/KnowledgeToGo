# -*- coding: utf-8 -*-

#  Local ingest for Calibre-Web, carried by Knowledge to Go (K2Go) as an overlay on the
#  iiab Calibre-Web fork (https://github.com/iiab/calibre-web).
#    Copyright (C) 2026 AppDevForAll
#
#  This program is free software: you can redistribute it and/or modify
#  it under the terms of the GNU General Public License as published by
#  the Free Software Foundation, either version 3 of the License, or
#  (at your option) any later version.
#
#  This program is distributed in the hope that it will be useful,
#  but WITHOUT ANY WARRANTY; without even the implied warranty of
#  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
#  GNU General Public License for more details.
#
#  You should have received a copy of the GNU General Public License
#  along with this program. If not, see <http://www.gnu.org/licenses/>.

"""POST /k2go/ingest: add a file that is already on this host to the library, with no upload.

Content Exchange (conex-core) pulls a file with rsync into one incoming dir on the library volume.
This route then MOVES (renames) the file into the library. Compared with /upload there is no
request body in RAM (Tornado buffers the whole body), no multipart spool, no temp copy, and the
type check reads only the first 64 KiB. So a multi-GB video needs 1x its size on disk, not 4x.

Guards:
- a logged-in user with the upload role (and the CSRF token, as for every POST);
- the path (and the optional cover) must resolve INSIDE the incoming dir (realpath, so a
  symlink or a '..' cannot reach another file);
- the extension and the content type as /upload checks them.

Form fields:
- path (required): the file to add.
- sha256 (optional): 64 hex chars, stored as the identifier "sha256" of the new book.
- cover (optional, video only): an image in the incoming dir, used as the cover in place of a
  frame that ffmpeg would decode from the video.
- book_id (optional): add the file as one more format of this book, not as a new book.
- title, author (optional, new book only): the title and the authors ("A & B") the sender's
  library shows. They replace what Calibre-Web reads from the file, so a book that moves between
  boxes keeps its names (a file name "<title> - <author>" would else become the title).

Answer: JSON. 200 {"book_id": N} on success. On a refusal a real error code with
{"error": "..."}: 400 bad field, 403 path outside the incoming dir, 409 format already present,
415 type not allowed, 422 not a file or no such book, 500 database or move error.
"""

import os
import re
import zipfile
from shutil import move

from flask import Blueprint, request, jsonify
from flask_babel import gettext as _
from markupsafe import Markup
from sqlalchemy.exc import OperationalError, IntegrityError
from sqlalchemy.orm.exc import StaleDataError

from . import config, db, calibre_db, helper, logger, uploader
from .binary_helper import resolve_binary_path, SUPPORTED_UNRAR_BINARIES
from .editbooks import upload_required, create_book_on_upload, edit_book_comments, move_coverfile
from .file_helper import get_mimetype
from .usermanagement import user_login_required

try:
    import magic
except (ImportError, FileNotFoundError):
    magic = None

k2go_ingest = Blueprint('k2go_ingest', __name__)
log = logger.create()

# The one dir this route takes files from. conex-core writes there (CONEX_PARTIAL_DIR + /calibre).
INGEST_DIR = os.environ.get("K2GO_INGEST_DIR", "/library/.conex-partial/calibre")
SNIFF_BYTES = 64 * 1024
VIDEO_EXTENSIONS = {"mp4", "webm", "mkv"}
COVER_EXTENSIONS = {"jpg", "jpeg", "png", "webp"}
_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
META_MAX_CHARS = 1024


def _meta_field(name):
    """The stripped form field, None when it is absent or empty, False when it is not valid
    (a control character, or longer than META_MAX_CHARS)."""
    value = request.form.get(name, "").strip()
    if not value:
        return None
    if len(value) > META_MAX_CHARS or any(ord(c) < 32 or ord(c) == 127 for c in value):
        return False
    return value


def _refuse(status, message):
    log.warning("k2go ingest refused (%s): %s", status, message)
    return jsonify(error=message), status


def _inside_incoming(raw):
    """The real path of ``raw`` when it resolves strictly inside the incoming dir, else None."""
    if not raw or "\0" in raw:
        return None
    root = os.path.realpath(INGEST_DIR)
    real = os.path.realpath(raw)
    try:
        if real == root or os.path.commonpath([root, real]) != root:
            return None
    except ValueError:
        return None
    return real


def _type_allowed(path, allowed_extensions):
    """The /upload content check (file_helper.validate_mime_type), on the first SNIFF_BYTES only:
    that one reads the whole file into RAM."""
    if not config.config_check_extensions or allowed_extensions == ['']:
        return True
    if magic is None:
        log.error("python-magic is not available: cannot check the file type")
        return False
    allowed_mimetypes = []
    for ext in allowed_extensions:
        try:
            allowed_mimetypes.append(get_mimetype("." + ext))
        except KeyError:
            log.error("Unknown mimetype for extension: %s", ext)
    with open(path, "rb") as handle:
        head = handle.read(SNIFF_BYTES)
    found = magic.Magic(mime=True).from_buffer(head)
    if any(mime_type in found for mime_type in allowed_mimetypes):
        return True
    if "zip" in found:
        # Some epubs show up as zip. ZipFile reads the central directory with seeks, not the file.
        try:
            with zipfile.ZipFile(path) as archive:
                return "mimetype" in archive.namelist()
        except (zipfile.BadZipFile, OSError):
            return False
    log.error("Mimetype '%s' not found in allowed types", found)
    return False


@k2go_ingest.route("/k2go/ingest", methods=["POST"])
@user_login_required
@upload_required
def ingest():
    if config.config_use_google_drive:
        return _refuse(501, "local ingest does not support Google Drive")
    raw_path = request.form.get("path", "")
    if not raw_path:
        return _refuse(400, "path is required")
    path = _inside_incoming(raw_path)
    if path is None:
        return _refuse(403, "path is outside the incoming dir")
    if not os.path.isfile(path):
        return _refuse(422, "path is not a file")
    root_name, dot_ext = os.path.splitext(os.path.basename(path))
    ext = dot_ext[1:].lower()
    allowed = config.config_upload_formats.split(',')
    if not ext:
        return _refuse(415, "the file has no extension")
    if ext not in allowed and '' not in allowed:
        return _refuse(415, "extension '{}' is not allowed".format(ext))
    if not _type_allowed(path, allowed):
        return _refuse(415, "file type is not allowed")
    title, author = _meta_field("title"), _meta_field("author")
    if title is False or author is False:
        return _refuse(400, "title and author: up to {} characters, no control characters".format(
            META_MAX_CHARS))
    sha256 = request.form.get("sha256", "").lower()
    if sha256 and not _SHA256_RE.match(sha256):
        return _refuse(400, "sha256 must be 64 hex characters")
    cover = None
    if request.form.get("cover"):
        cover = _inside_incoming(request.form["cover"])
        if (cover is None or cover == path or not os.path.isfile(cover)
                or os.path.splitext(cover)[1][1:].lower() not in COVER_EXTENSIONS):
            return _refuse(403, "cover is not an image inside the incoming dir")
    calibre_db.create_functions(config)
    try:
        if request.form.get("book_id"):
            return _add_format(request.form["book_id"], path, ext)
        return _add_book(path, root_name, dot_ext, cover, sha256, title, author)
    except (OperationalError, IntegrityError, StaleDataError) as e:
        calibre_db.session.rollback()
        log.error_or_exception("Database error: {}".format(e))
        return _refuse(500, "database error")


def _add_book(path, root_name, dot_ext, cover, sha256, title=None, author=None):
    if cover and dot_ext[1:].lower() in VIDEO_EXTENSIONS:
        # image_metadata expects the cover next to the file, as uploader.process leaves it.
        os.replace(cover, os.path.splitext(path)[0] + '.cover.jpg')
        meta = uploader.image_metadata(path, root_name, dot_ext)
        meta = meta._replace(author=_('Unknown'))
    else:
        meta = uploader.process(path, root_name, dot_ext,
                                resolve_binary_path(config.config_rarfile_location, SUPPORTED_UNRAR_BINARIES))
    if title:
        meta = meta._replace(title=title)
    if author:
        meta = meta._replace(author=author)
    db_book, input_authors, title_dir = create_book_on_upload(False, meta)
    modify_date = edit_book_comments(Markup(meta.description).unescape(), db_book)
    if sha256:
        known = [i for i in db_book.identifiers if i.type.lower() == "sha256"]
        if known:
            known[0].val = sha256
        else:
            calibre_db.session.add(db.Identifiers(sha256, "sha256", db_book.id))
    # The one move: a rename from the incoming dir into the book dir (same volume).
    error = helper.update_dir_structure(db_book.id, config.get_book_path(), input_authors[0],
                                        meta.file_path, title_dir + meta.extension.lower())
    if error:
        calibre_db.session.rollback()
        return _refuse(500, "could not move the file into the library: {}".format(error))
    move_coverfile(meta, db_book)
    if modify_date:
        calibre_db.set_metadata_dirty(db_book.id)
    calibre_db.session.commit()
    helper.add_book_to_thumbnail_cache(db_book.id)
    log.info("k2go ingest: added book %s", db_book.id)
    return jsonify(book_id=db_book.id)


def _add_format(raw_book_id, path, ext):
    try:
        book_id = int(raw_book_id)
    except ValueError:
        return _refuse(400, "book_id must be an integer")
    book = calibre_db.get_book(book_id)
    if book is None:
        return _refuse(422, "no such book")
    if calibre_db.get_book_format(book_id, ext.upper()):
        return _refuse(409, "the book already has this format")
    # Same stem as the book's other formats, so Calibre finds every format by data.name.
    file_name = book.data[0].name if book.data else book.path.rsplit('/', 1)[-1]
    book_dir = os.path.normpath(os.path.join(config.get_book_path(), book.path))
    dest = os.path.join(book_dir, file_name + '.' + ext)
    if os.path.exists(dest):
        return _refuse(409, "a file with this name is already in the book dir")
    os.makedirs(book_dir, exist_ok=True)
    move(path, dest)
    try:
        calibre_db.session.add(db.Data(book_id, ext.upper(), os.path.getsize(dest), file_name))
        calibre_db.session.commit()
    except (OperationalError, IntegrityError, StaleDataError):
        move(dest, path)  # give the file back, so the library holds no file without a row
        raise
    log.info("k2go ingest: added format %s to book %s", ext.upper(), book_id)
    return jsonify(book_id=book_id)
