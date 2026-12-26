#!/usr/bin/env python3
# =============================================================================
# Name        : help_l10n.py  (K2GO-689)
# Author      : AppDevForAll
# Copyright   : Copyright (c) 2026 AppDevForAll
# Description : Translate the Help+Manual export (static/k2go-docs/content/, English, the one
#               source) into each language that has a PO file in static/k2go-docs/l10n/.
#
# The English export is the only source. Each language keeps one PO file. A PO entry is one text
# segment of the manual (a paragraph, a heading, a menu label, a title attribute), keyed by its
# English text. Inline markup inside a segment shows as numbered placeholders: <1>...</1>, <2/>.
# A segment with no translation (or a bad one) stays in English. So a new English export only adds
# or removes entries; the translations that did not change are kept.
#
# A derived language has no PO file: it is made from the PO file of another language (DERIVED),
# with the same rule as the app strings (K2GO-693): Latin Serbian (sr-Latn) from sr.po through the
# letter map, Norwegian Nynorsk (nn) as a copy of nb.po.
#
# Only the files that carry text are translated (the topic pages, the topic scripts in jstopics/,
# the contents script). The skin (css, js, images) is not copied: the app and the box take it from
# the English manual. A missing translated file also falls back to the English file.
#
# Commands:
#   extract                 Write static/k2go-docs/l10n/help-manual.pot from the English export.
#   update                  Merge the POT into every <lang>.po (keep translations, add new
#                           entries, drop removed entries).
#   check [--strict]        Report the coverage of each language and the bad translations.
#   build --tar-dir DIR     Write DIR/<lang>.tar.xz for each language (the APK assets).
#   build --site-dir DIR    Write DIR/<lang>/ for each language, link the skin from DIR, and write
#                           DIR/languages.json (the box web root, /k2go-docs/).
#
# Python 3 standard library only, so the Gradle build and the box need no extra package
# (tools/i18n/gen_locale_variants.py is also standard library for the Serbian map).
# =============================================================================
import argparse
import html
import io
import json
import lzma
import os
import re
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
CONTENT = os.path.join(REPO, "static", "k2go-docs", "content")
L10N = os.path.join(REPO, "static", "k2go-docs", "l10n")
POT_NAME = "help-manual.pot"

# The app strings and the manual use one Serbian Cyrillic -> Latin map.
sys.path.insert(0, os.path.join(REPO, "tools", "i18n"))
from gen_locale_variants import sr_latin  # noqa: E402

# {derived language: (the language of its PO file, the text conversion)}. A derived language
# never reads a PO file of its own name.
DERIVED = {"sr-Latn": ("sr", sr_latin), "nn": ("nb", lambda text: text)}

# The files that carry text. Everything else is the skin and is shared with English.
HTML_EXT = (".html", ".htm")
JS_TEXT_FILES = ("js/hmcontent.js",)
JS_TEXT_DIRS = ("jstopics/",)

# JS fields that hold text (plain) or markup (html). Keywords and descriptions feed only the
# English search and the keyword index, which a translated manual does not use.
JS_PLAIN_FIELDS = ("hmTitle", "hmTitlePath", "hmBreadCrumbs", "cp")
JS_HTML_FIELDS = ("hmHeader", "hmBody")

# Attributes that the user can see or hear (tooltips, screen readers).
TEXT_ATTRS = ("title", "alt", "aria-label", "placeholder", "data-title")

BLOCK_TAGS = {
    "html", "head", "body", "title", "meta", "link", "base", "p", "div", "table", "thead",
    "tbody", "tfoot", "tr", "td", "th", "caption", "colgroup", "col", "ul", "ol", "li", "dl",
    "dt", "dd", "h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "nav", "header",
    "footer", "aside", "main", "form", "fieldset", "legend", "label", "button", "select",
    "option", "textarea", "input", "iframe", "noscript", "blockquote", "pre", "hr", "figure",
    "figcaption", "video", "audio", "source", "object", "embed", "canvas", "map", "area",
}
VOID_TAGS = {"img", "br", "wbr", "svg", "!--"}

TOKEN = re.compile(
    r"(<!--.*?-->|<script\b.*?</script\s*>|<style\b.*?</style\s*>|<svg\b.*?</svg\s*>|<[^>]*>)",
    re.S | re.I)
TAG_NAME = re.compile(r"<\s*(/?)\s*([A-Za-z][A-Za-z0-9]*|!--)")
ATTR = re.compile(r"""(\s)([A-Za-z_:][-A-Za-z0-9_:.]*)(\s*=\s*)("[^"]*"|'[^']*')""")
LETTER = re.compile(r"[^\W\d_]", re.U)
NOT_TEXT = re.compile(r"^(\S+://\S+|[^\s@]+@[^\s@]+\.\w+|[\w.-]+\.(html?|js|css|png|gif|svg))$")
WS = re.compile(r"\s+")
PLACEHOLDER = re.compile(r"<(/?)(\d+)(/?)>")
JS_FIELD = re.compile(r'(\b[A-Za-z_]\w*)(\s*:\s*)"((?:[^"\\]|\\.)*)"')
HTML_LANG = re.compile(r'(<html\b[^>]*?\blang=")([^"]*)(")', re.I)
HEAD_END = re.compile(r"</head\s*>", re.I)

# Added to each translated page: long words and links in some languages have no break point and
# widen the page past a phone screen (seen with right-to-left text on the box home page).
L10N_STYLE = "<style>a{overflow-wrap:anywhere}</style>"


def log(msg):
    print("[help-l10n] " + msg, file=sys.stderr)


# ---------------------------------------------------------------------------------------------
# Empty classes: a span whose only attribute is a class with no CSS rule body changes nothing on
# the page. The segmenter removes it, so one sentence is not cut into many pieces.
# ---------------------------------------------------------------------------------------------
def empty_span_classes(content_dir):
    css = os.path.join(content_dir, "css", "hmprojectstyles.css")
    out = set()
    if not os.path.isfile(css):
        return out
    text = open(css, encoding="utf-8-sig", errors="replace").read()
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    for sel, body in re.findall(r"([^{}]+)\{([^}]*)\}", text):
        if body.strip():
            continue
        for part in sel.split(","):
            m = re.fullmatch(r"\s*span\.([A-Za-z0-9_-]+)\s*", part)
            if m:
                out.add(m.group(1))
    return out


# ---------------------------------------------------------------------------------------------
# Segments
# ---------------------------------------------------------------------------------------------
class Tag:
    __slots__ = ("raw", "name", "closing", "void")

    def __init__(self, raw):
        self.raw = raw
        m = TAG_NAME.match(raw)
        low = raw[:8].lower()
        if low.startswith("<!--"):
            self.name, self.closing = "!--", False
        elif low.startswith("<script") or low.startswith("<style"):
            self.name, self.closing = "script", False
        elif m:
            self.name, self.closing = m.group(2).lower(), m.group(1) == "/"
        else:
            self.name, self.closing = "?", False
        self.void = self.name in VOID_TAGS or raw.rstrip().endswith("/>")

    @property
    def block(self):
        # svg is a skin icon (content pictures are img): a boundary, so the labels of a row of
        # icon buttons (Prev, Top, Next) become one segment each.
        return self.name in BLOCK_TAGS or self.name in ("script", "svg", "?")


def tokenize(src):
    """Split markup into text strings and Tag objects."""
    out = []
    for i, part in enumerate(TOKEN.split(src)):
        if not part:
            continue
        out.append(Tag(part) if i % 2 else part)
    return out


def is_transparent(tag, empty_classes):
    """A <span class="x"> with no other attribute and an empty CSS rule, or its end tag."""
    if tag.name != "span":
        return False
    if tag.closing:
        return True  # checked against its start tag by the caller
    attrs = ATTR.findall(tag.raw)
    if len(attrs) != 1 or attrs[0][1].lower() != "class":
        return False
    return attrs[0][3][1:-1].strip() in empty_classes


def has_letter(token):
    return isinstance(token, str) and LETTER.search(html.unescape(token)) is not None


def is_blank(token):
    return isinstance(token, str) and not html.unescape(token).strip(" \t\r\n")


def is_open(token):
    return isinstance(token, Tag) and not token.closing and not token.void


def is_close(token):
    return isinstance(token, Tag) and token.closing


def list_marker(tokens):
    """Indexes of a list marker at the start of a run: Help+Manual writes the number or bullet of a
    list item ("1.", "o", a bullet) in a span with display:inline-block and a negative left margin.
    The marker is not text to translate."""
    i = 0
    while i < len(tokens) and is_blank(tokens[i]):
        i += 1
    if i >= len(tokens) or not is_open(tokens[i]) or tokens[i].name != "span":
        return set()
    raw = tokens[i].raw.replace(" ", "").lower()
    if "display:inline-block" not in raw or "margin-left:-" not in raw:
        return set()
    end = pairs(tokens[i:]).get(0)
    return set(range(i, i + end + 1)) if end is not None else set()


def pairs(tokens):
    """Index pairs {open: close, close: open} of the start and end tags that match."""
    out, stack = {}, []
    for i, t in enumerate(tokens):
        if is_open(t):
            stack.append(i)
        elif is_close(t):
            for j in range(len(stack) - 1, -1, -1):
                if tokens[stack[j]].name == t.name:
                    out[stack[j]] = i
                    out[i] = stack[j]
                    del stack[j:]
                    break
    return out


class Segment:
    """One run of inline content between block tags, split into prefix, body and suffix.

    The body starts at the first text with a letter and ends after the last text with a letter
    (plus the end tags that close what the body opened). Prefix and suffix keep their markup
    unchanged (list numbers, icons, wrappers)."""

    def __init__(self, tokens, empty_classes):
        self.tokens = tokens
        marker = list_marker(tokens)
        letters = [i for i, t in enumerate(tokens) if has_letter(t) and i not in marker]
        if not letters:
            self.msgid = None
            return
        first, last = letters[0], letters[-1]
        start, end = first, last + 1
        # Grow: the start tags just before the first letter and the end tags just after the last,
        # with the punctuation next to them (an opening quote before a bold word, ".)" after it):
        # the translator must be able to change it, for example to a full-width stop.
        while start > 0 and start - 1 not in marker and (isinstance(tokens[start - 1], str)
                                                          or is_open(tokens[start - 1])):
            start -= 1
        while end < len(tokens) and (isinstance(tokens[end], str) or is_close(tokens[end])):
            end += 1
        # Shrink: blanks, tags with no partner inside, and one pair that wraps the whole body.
        while start < end:
            match = pairs(tokens[start:end])
            n = end - start
            if is_blank(tokens[start]) or (isinstance(tokens[start], Tag) and 0 not in match
                                           and not has_letter(tokens[start])):
                start += 1
            elif is_blank(tokens[end - 1]) or (isinstance(tokens[end - 1], Tag)
                                               and (n - 1) not in match):
                end -= 1
            elif match.get(0) == n - 1 and not is_transparent(tokens[start], empty_classes):
                start += 1
                end -= 1
            else:
                break
        self.prefix = tokens[:start]
        self.body = tokens[start:end]
        self.suffix = tokens[end:]
        self.msgid, self.slots = self._encode(empty_classes)
        if NOT_TEXT.match(self.msgid):
            self.msgid = None  # a URL, a mail address or a file name: the same in every language

    def _encode(self, empty_classes):
        parts, slots, stack, dropped = [], {}, [], []
        n = 0
        for t in self.body:
            if not isinstance(t, Tag):
                parts.append(html.unescape(t).replace("<", "&lt;").replace(">", "&gt;"))
                continue
            if t.closing:
                if dropped and dropped[-1] == len(stack) and t.name == "span":
                    dropped.pop()
                    continue
                if stack and stack[-1][0] == t.name:
                    _, num = stack.pop()
                    parts.append("</%d>" % num)
                    slots["/%d" % num] = t
                    continue
                n += 1
                parts.append("<%d/>" % n)
                slots[str(n)] = t
                continue
            if is_transparent(t, empty_classes):
                dropped.append(len(stack))
                continue
            n += 1
            if t.void:
                parts.append("<%d/>" % n)
            else:
                parts.append("<%d>" % n)
                stack.append((t.name, n))
            slots[str(n)] = t
        text = WS.sub(" ", "".join(parts)).strip()
        # A tag that the body opened but did not close keeps its number; mark it as void.
        for name, num in stack:
            text = text.replace("<%d>" % num, "<%d/>" % num)
        return text, slots

    def render(self, translation, attr_fn):
        """Markup for this segment with the translated body (or None = keep the original)."""
        head = "".join(t if isinstance(t, str) else attr_fn(t.raw) for t in self.prefix)
        tail = "".join(t if isinstance(t, str) else attr_fn(t.raw) for t in self.suffix)
        if translation is None:
            body = "".join(t if isinstance(t, str) else attr_fn(t.raw) for t in self.body)
            return head + body + tail

        def repl(m):
            close, num, void = m.group(1), m.group(2), m.group(3)
            tag = self.slots.get(("/" if close else "") + num)
            return attr_fn(tag.raw) if tag else ""

        pieces = []
        pos = 0
        for m in PLACEHOLDER.finditer(translation):
            pieces.append(escape_text(translation[pos:m.start()]))
            pieces.append(repl(m))
            pos = m.end()
        pieces.append(escape_text(translation[pos:]))
        return head + "".join(pieces) + tail


def escape_text(text):
    # msgid keeps < and > as &lt; &gt; so placeholders are the only tags; & stays literal. A < or >
    # that a translation writes outside its placeholders is text too: escape it, so a translation
    # can never add markup to the page.
    return (text.replace("&", "&amp;").replace("&amp;lt;", "&lt;").replace("&amp;gt;", "&gt;")
            .replace("<", "&lt;").replace(">", "&gt;"))


def segments_of(tokens, empty_classes):
    """Yield (kind, item): ("tag", Tag) for block tags, ("seg", Segment) for inline runs."""
    run = []
    for t in tokens:
        if isinstance(t, Tag) and t.block:
            if run:
                yield "seg", Segment(run, empty_classes)
                run = []
            yield "tag", t
        else:
            run.append(t)
    if run:
        yield "seg", Segment(run, empty_classes)


def attr_texts(raw):
    """The visible attribute values of one tag, as (attribute, value) pairs."""
    out = []
    if raw.startswith("<!--") or raw[:7].lower() in ("<script", "<style>") or \
            raw[:6].lower() == "<style":
        return out
    for _, name, _, val in ATTR.findall(raw):
        if name.lower() not in TEXT_ATTRS:
            continue
        v = html.unescape(val[1:-1]).strip()
        if not LETTER.search(v):
            continue
        if " " not in v and re.search(r"[_\d./]", v):
            continue  # an id or a file name, not text
        out.append((name, v))
    return out


def translate_attrs(raw, lookup):
    def repl(m):
        lead, name, eq, val = m.groups()
        if name.lower() not in TEXT_ATTRS:
            return m.group(0)
        v = html.unescape(val[1:-1]).strip()
        tr = lookup(v) if (LETTER.search(v) and not (" " not in v and re.search(r"[_\d./]", v))) \
            else None
        if tr is None:
            return m.group(0)
        q = val[0]
        return lead + name + eq + q + html.escape(tr, quote=True) + q
    if raw.startswith("<!--") or raw[:7].lower() == "<script" or raw[:6].lower() == "<style":
        return raw
    return ATTR.sub(repl, raw)


# ---------------------------------------------------------------------------------------------
# One manual file: walk it, collect msgids, or render it with a lookup.
# ---------------------------------------------------------------------------------------------
def walk_html(src, empty_classes, lookup=None, collect=None):
    out = []
    attr_fn = (lambda raw: translate_attrs(raw, lookup)) if lookup else (lambda raw: raw)
    for kind, item in segments_of(tokenize(src), empty_classes):
        if kind == "tag":
            if collect is not None:
                for _, v in attr_texts(item.raw):
                    collect(v)
            out.append(attr_fn(item.raw))
            continue
        seg = item
        if collect is not None:
            for t in seg.tokens:
                if isinstance(t, Tag):
                    for _, v in attr_texts(t.raw):
                        collect(v)
            if seg.msgid:
                collect(seg.msgid)
        if seg.msgid is None:
            out.append("".join(t if isinstance(t, str) else attr_fn(t.raw) for t in seg.tokens))
        else:
            tr = lookup(seg.msgid, seg.msgid) if lookup else None
            out.append(seg.render(tr, attr_fn))
    return walk_title_bar("".join(out), lookup, collect)


# The skin script of each page sets the window title from JS strings: titleBarText = "<topic>"
# and titleBarText = "<project>" + " \> " + "<topic>". They are the topic titles of the TOC.
TITLE_BAR = re.compile(r'(titleBarText = (?:"(?:[^"\\]|\\.)*" \+ " \\> " \+ )?)"((?:[^"\\]|\\.)*)"')


def walk_title_bar(src, lookup, collect):
    def repl(m):
        text = js_unescape(m.group(2))
        if not LETTER.search(text):
            return m.group(0)
        if collect is not None:
            collect(text)
        tr = lookup(text) if lookup else None
        if tr is None:
            return m.group(0)
        return m.group(1) + '"' + js_escape(tr) + '"'
    out = TITLE_BAR.sub(repl, src)
    return out if lookup else src


def walk_js(src, empty_classes, lookup=None, collect=None):
    def repl(m):
        key, sep, raw = m.groups()
        if key not in JS_PLAIN_FIELDS and key not in JS_HTML_FIELDS:
            return m.group(0)
        value = js_unescape(raw)
        if key in JS_HTML_FIELDS:
            new = walk_html(value, empty_classes, lookup, collect)
        else:
            msgid = WS.sub(" ", value).strip()
            if not LETTER.search(msgid):
                return m.group(0)
            if collect is not None:
                collect(msgid)
            tr = lookup(msgid, msgid) if lookup else None
            new = value if tr is None else tr
        if new == value:
            return m.group(0)
        enc = js_escape(new)
        return key + sep + '"' + enc + '"'
    return JS_FIELD.sub(repl, src)


JS_ESC = re.compile(r"\\(u[0-9A-Fa-f]{4}|x[0-9A-Fa-f]{2}|.)", re.S)
JS_SIMPLE = {"n": "\n", "r": "\r", "t": "\t", "b": "\b", "f": "\f", "v": "\v", "0": "\0"}


def js_unescape(raw):
    def repl(m):
        e = m.group(1)
        if e[0] in "ux" and len(e) > 1:
            return chr(int(e[1:], 16))
        return JS_SIMPLE.get(e, e)
    return JS_ESC.sub(repl, raw)


def js_escape(text):
    return (text.replace("\\", "\\\\").replace('"', '\\"').replace("/", "\\/")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t"))


def text_files(content_dir):
    out = []
    for root, _, names in os.walk(content_dir):
        for name in names:
            rel = os.path.relpath(os.path.join(root, name), content_dir).replace("\\", "/")
            if rel.endswith(HTML_EXT) or rel in JS_TEXT_FILES or rel.startswith(JS_TEXT_DIRS):
                out.append(rel)
    return sorted(out)


def read_text(path):
    data = open(path, "rb").read()
    bom = data.startswith(b"\xef\xbb\xbf")
    return data.decode("utf-8-sig"), bom


# ---------------------------------------------------------------------------------------------
# PO files (a minimal reader and writer)
# ---------------------------------------------------------------------------------------------
def po_unquote(s):
    return json.loads(s) if s.startswith('"') else s


def po_quote(s):
    return json.dumps(s, ensure_ascii=False)


def read_po(path):
    """Return {msgid: msgstr} for the translated, not fuzzy entries, and the header text."""
    entries, header = {}, ""
    msgid = msgstr = None
    field = None
    fuzzy = False

    def flush():
        nonlocal header
        if msgid is None:
            return
        if msgid == "":
            header = msgstr or ""
        elif msgstr and not fuzzy:
            entries[msgid] = msgstr

    for line in open(path, encoding="utf-8"):
        line = line.rstrip("\n")
        if not line.strip():
            flush()
            msgid = msgstr = field = None
            fuzzy = False
            continue
        if line.startswith("#,") and "fuzzy" in line:
            fuzzy = True
        elif line.startswith("#"):
            continue
        elif line.startswith("msgid "):
            msgid, field = po_unquote(line[6:].strip()), "id"
        elif line.startswith("msgstr "):
            msgstr, field = po_unquote(line[7:].strip()), "str"
        elif line.startswith('"'):
            if field == "id":
                msgid += po_unquote(line.strip())
            elif field == "str":
                msgstr += po_unquote(line.strip())
    flush()
    return entries, header


def write_po(path, header, items):
    """items: list of (refs, msgid, msgstr)."""
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write('msgid ""\nmsgstr ""\n')
        for line in header.splitlines(True):
            f.write(po_quote(line) + "\n")
        for refs, msgid, msgstr in items:
            f.write("\n")
            if refs:
                f.write("#: " + " ".join(sorted(refs)) + "\n")
            f.write("msgid " + po_quote(msgid) + "\n")
            f.write("msgstr " + po_quote(msgstr) + "\n")


def pot_header():
    return ("Project-Id-Version: K2Go help manual\n"
            "MIME-Version: 1.0\n"
            "Content-Type: text/plain; charset=UTF-8\n"
            "Content-Transfer-Encoding: 8bit\n"
            "X-Note: Generated by tools/docs/help_l10n.py extract. Keep the <1>...</1> and <2/> "
            "placeholders: each one is the markup of the English text.\n")


def placeholders(text):
    return sorted(m.group(0) for m in PLACEHOLDER.finditer(text))


def valid(msgid, msgstr):
    return placeholders(msgid) == placeholders(msgstr)


# ---------------------------------------------------------------------------------------------
# Commands
# ---------------------------------------------------------------------------------------------
def collect_msgids(content_dir):
    empty = empty_span_classes(content_dir)
    order, refs = [], {}
    for rel in text_files(content_dir):
        src, _ = read_text(os.path.join(content_dir, rel))

        def collect(msgid, rel=rel):
            if msgid not in refs:
                refs[msgid] = set()
                order.append(msgid)
            refs[msgid].add(rel)
        if rel.endswith(HTML_EXT):
            walk_html(src, empty, collect=collect)
        else:
            walk_js(src, empty, collect=collect)
    return order, refs


def languages(l10n_dir):
    return sorted(n[:-3] for n in os.listdir(l10n_dir) if n.endswith(".po")) \
        if os.path.isdir(l10n_dir) else []


def all_languages(l10n_dir):
    """The PO languages, and each derived language whose source language has a PO file."""
    langs = languages(l10n_dir)
    return sorted(set(langs) | {d for d, (src, _) in DERIVED.items() if src in langs})


def cmd_extract(args):
    order, refs = collect_msgids(args.content)
    os.makedirs(args.l10n, exist_ok=True)
    path = os.path.join(args.l10n, POT_NAME)
    write_po(path, pot_header(), [(refs[m], m, "") for m in order])
    words = sum(len(WS.split(PLACEHOLDER.sub(" ", m).strip())) for m in order)
    log("%d segments, about %d words -> %s" % (len(order), words, os.path.relpath(path, REPO)))


def cmd_update(args):
    order, refs = collect_msgids(args.content)
    for lang in languages(args.l10n):
        path = os.path.join(args.l10n, lang + ".po")
        old, header = read_po(path)
        kept = sum(1 for m in order if m in old)
        write_po(path, header or pot_header(), [(refs[m], m, old.get(m, "")) for m in order])
        log("%s: %d of %d segments translated, %d removed" %
            (lang, kept, len(order), len([m for m in old if m not in refs])))


def load_language(l10n_dir, lang):
    if lang in DERIVED:
        src, convert = DERIVED[lang]
        good, bad = load_language(l10n_dir, src)
        try:
            return {m: convert(t) for m, t in good.items()}, bad
        except ValueError as e:
            raise ValueError("%s (the text comes from %s.po)" % (e, src))
    entries, _ = read_po(os.path.join(l10n_dir, lang + ".po"))
    good, bad = {}, []
    for msgid, msgstr in entries.items():
        if valid(msgid, msgstr):
            good[msgid] = msgstr
        else:
            bad.append(msgid)
    return good, bad


def cmd_check(args):
    order, _ = collect_msgids(args.content)
    failed = False
    for lang in all_languages(args.l10n):
        try:
            good, bad = load_language(args.l10n, lang)
        except ValueError as e:
            log("%s: %s" % (lang, e))
            failed = True
            continue
        done = sum(1 for m in order if m in good)
        log("%s: %d of %d segments translated (%d%%), %d with bad placeholders%s" %
            (lang, done, len(order), 100 * done // max(1, len(order)), len(bad),
             " (made from %s.po)" % DERIVED[lang][0] if lang in DERIVED else ""))
        for m in bad[:5]:
            log("  bad: " + m[:100])
        failed = failed or bool(bad)
    if failed and args.strict:
        sys.exit(1)


def translate_language(content_dir, l10n_dir, lang):
    """Return {relative path: bytes} of the translated text files of one language."""
    empty = empty_span_classes(content_dir)
    good, bad = load_language(l10n_dir, lang)
    if bad:
        log("%s: %d translations have bad placeholders; they stay in English" % (lang, len(bad)))

    def lookup(msgid, default=None):
        return good.get(msgid)

    out = {}
    for rel in text_files(content_dir):
        src, bom = read_text(os.path.join(content_dir, rel))
        if rel.endswith(HTML_EXT):
            new = walk_html(src, empty, lookup=lookup)
            new = HTML_LANG.sub(lambda m: m.group(1) + lang + m.group(3), new, count=1)
            new = HEAD_END.sub(lambda m: L10N_STYLE + m.group(0), new, count=1)
        else:
            new = walk_js(src, empty, lookup=lookup)
        data = new.encode("utf-8")
        out[rel] = (b"\xef\xbb\xbf" + data) if bom else data
    return out


def cmd_build(args):
    langs = all_languages(args.l10n)
    if args.tar_dir:
        os.makedirs(args.tar_dir, exist_ok=True)
        for old in os.listdir(args.tar_dir):
            if old.endswith(".tar.xz") and old[:-7] not in langs:
                os.remove(os.path.join(args.tar_dir, old))
    for lang in langs:
        files = translate_language(args.content, args.l10n, lang)
        if args.tar_dir:
            path = os.path.join(args.tar_dir, lang + ".tar.xz")
            write_tar_xz(path, files)
            log("%s: %d files -> %s (%d bytes)" % (lang, len(files), path, os.path.getsize(path)))
        if args.site_dir:
            write_site(args.site_dir, lang, files, langs)
    if args.site_dir:
        with open(os.path.join(args.site_dir, "languages.json"), "w", encoding="utf-8") as f:
            json.dump({"languages": langs}, f)
        log("site: %d languages -> %s" % (len(langs), args.site_dir))


def write_tar_xz(path, files):
    """A plain ustar archive (the tar in the APK reads it), fixed times, sorted, owner 0."""
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.USTAR_FORMAT) as tar:
        for rel in sorted(files):
            info = tarfile.TarInfo(rel)
            info.size = len(files[rel])
            info.mtime = 0
            info.mode = 0o644
            tar.addfile(info, io.BytesIO(files[rel]))
    tmp = path + ".tmp"
    with open(tmp, "wb") as f:
        f.write(lzma.compress(raw.getvalue(), preset=9 | lzma.PRESET_EXTREME))
    os.replace(tmp, path)


def write_site(site_dir, lang, files, langs):
    """DIR/<lang>/ holds the translated files; every other skin entry is a link into DIR/."""
    root = os.path.join(site_dir, lang)
    for rel, data in files.items():
        dest = os.path.join(root, rel)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as f:
            f.write(data)
    skip = set(langs) | {"languages.json"}
    link_skin(site_dir, root, "", skip)


def link_skin(site_dir, root, sub, skip):
    """Link each English entry that the language does not have. A folder that the language has
    in part (jstopics/, js/) gets links one level down."""
    for name in sorted(os.listdir(os.path.join(site_dir, sub))):
        if not sub and name in skip:
            continue
        rel = os.path.join(sub, name)
        dest = os.path.join(root, rel)
        if os.path.islink(dest):
            continue
        if os.path.isdir(dest):
            if os.path.isdir(os.path.join(site_dir, rel)):
                link_skin(site_dir, root, rel, skip)
            continue
        if os.path.exists(dest):
            continue
        os.symlink(os.path.relpath(os.path.join(site_dir, rel), os.path.dirname(dest)), dest)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--content", default=CONTENT, help="the English export (default: %(default)s)")
    p.add_argument("--l10n", default=L10N, help="the POT and PO files (default: %(default)s)")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("extract")
    sub.add_parser("update")
    c = sub.add_parser("check")
    c.add_argument("--strict", action="store_true", help="exit 1 when a translation is bad")
    b = sub.add_parser("build")
    b.add_argument("--tar-dir")
    b.add_argument("--site-dir")
    args = p.parse_args()
    if args.cmd == "build" and not (args.tar_dir or args.site_dir):
        p.error("build needs --tar-dir or --site-dir")
    {"extract": cmd_extract, "update": cmd_update, "check": cmd_check, "build": cmd_build}[args.cmd](args)


if __name__ == "__main__":
    main()
