# K2Go local ingest for Calibre-Web (`POST /k2go/ingest`)

A K2Go carry on the iiab Calibre-Web fork (https://github.com/iiab/calibre-web). It is not
offered upstream yet; that is the maintainer's decision.

## Why

Content Exchange (conex-core) moves a Calibre book between boxes with rsync. Then the book must
go into the receiver's Calibre-Web library. Through `/upload` that costs about 4x the file size
on disk and 2x-4x in RAM: Calibre-Web runs on Tornado (IIAB installs no gevent), which holds the
whole request body in RAM; Werkzeug spools it to a temp file; Calibre-Web saves a second temp
copy; and the type check reads the whole file into RAM. A multi-GB video does not fit on a phone.

The local-ingest route takes a file that is already on the library volume and MOVES it (rename)
into the library: 1x the size on disk, no RAM copy. Calibre-Web stays the one owner of its
library (it writes `metadata.db` and the book dir, as for `/upload`).

## Files

- `k2go_ingest.py`: the route (a Flask blueprint). It goes to `cps/k2go_ingest.py`.
- `register-k2go-ingest.patch`: two lines in `cps/main.py` that register the blueprint.
- The task that installs both: `tools/upstream-patches/patches/0013-calibre-web-k2go-local-ingest.patch`
  (in `roles/calibre-web/tasks/install.yml`). It takes the registration out before a `git pull`
  of Calibre-Web and puts it back after. If the registration no longer fits `cps/main.py`, the
  task fails: a bake never ships a half-patched Calibre-Web.

## Route

`POST /k2go/ingest`, form fields (CSRF token as for every POST):

| Field | Required | Meaning |
|---|---|---|
| `path` | yes | The file to add. It must resolve (realpath) inside the incoming dir. |
| `sha256` | no | 64 hex characters, stored as the identifier `sha256` of the new book. |
| `cover` | no | An image in the incoming dir. For a video it is the cover, so ffmpeg does not decode the video. |
| `book_id` | no | Add the file as one more format of this book, not as a new book. |
| `title` | no | New book only: the title to keep, in place of what Calibre-Web reads from the file. |
| `author` | no | New book only: the authors to keep (`A & B`), in place of what Calibre-Web reads from the file. |

Guards: a logged-in user with the upload role; the path inside the incoming dir; the extension
in the allowed upload formats; the content type from the first 64 KiB (when the extension check
is on).

`title` and `author` take up to 1024 characters and no control characters. Without them, a
file name `<title> - <author>` gives the title, and a book that moves from box to box gets a
longer title at each step.

Answers (JSON): `200 {"book_id": N}`; on a refusal `{"error": "..."}` with 400 (bad field),
403 (path outside the incoming dir), 409 (format already present), 415 (type not allowed),
422 (not a file, or no such book), 500 (database or move error), 501 (Google Drive library).

## Incoming dir

`K2GO_INGEST_DIR` in the Calibre-Web environment, default `/library/.conex-partial/calibre`. It
is conex-core's `CONEX_PARTIAL_DIR` + `/calibre`: change both together. It must be on the same
file system as the library (`/library/calibre-web`), so the move is a rename.

## Known limits

- If the move into the book dir fails half way, the database change is rolled back, but a file
  that already moved stays in the library dir with no book row.
- A client that times out while the route still works (for example ffmpeg on a video with no
  cover) can retry and add the book twice. conex-core waits up to 600 s for the answer.
- `iiab-update` (with or without `-f`) does not update Calibre-Web on a K2Go box. It stops before
  any `git pull` when `/opt/iiab/iiab` has a modified tracked file, and our patches modify some.
  `-f` makes the same check in the Calibre-Web dir, where the registration modifies `cps/main.py`.
  To update Calibre-Web, run the calibre-web role again: it takes the registration out first.
