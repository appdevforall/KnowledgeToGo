#!/usr/bin/env python3
"""Validate the K2Go web i18n locale files the way the browser reads them.

One track is checked:
  * index      -> static/site/lang/*.js           (loader: static/site/js/app.js, supportedLangs)

Each locale file is expected to assign `window.i18n = { "key": "value", ... };`.
For every track the script verifies, per file:
  * the file assigns window.i18n and parses without structural errors
  * no duplicate keys
  * the key set matches the English source of truth (missing / extra keys)
And per track:
  * the loader's supported-languages list matches the files on disk
    (a listed code with no file, or a file not listed, would misbehave in the browser)
  * every app UI language (controller/app/src/main/res/xml/locales_config.xml) has a
    locale file, so a user of an app language sees the box home page in that language
    (K2GO-688: Portuguese was in the app but not on the site)
  * every LANG_ALIASES entry in app.js points to a listed code, and a code that
    browsers never send (no: they send nb or nn) has an alias for each tag
And for the app (K2GO-693):
  * each app language folder that a person edits (res/values-*/strings.xml) uses the
    code that phones ask for: a translation under "no" shows English to every phone in
    Norwegian (phones ask for nb or nn)
  * the generated folders (tools/i18n/gen_locale_variants.py: sr-Latn, zh-Hant, nn, no)
    are in sync with their source, so an edit of the source alone fails here
And for the help manual (K2GO-689):
  * tools/docs/help_l10n.py check --strict passes: every translation keeps the placeholders
    of its English text, and the generated zh-Hant.po is in sync with zh-CN.po

Exit code is non-zero if any HARD error is found, so it can gate a commit or CI.
If `node` is on PATH, each file is additionally eval'd with node as an exact
browser-engine cross-check (best effort; skipped silently if node is absent).

Usage:  python3 tools/i18n/validate_i18n.py            # from the repo root
        python3 tools/i18n/validate_i18n.py --repo /path/to/repo
"""
import argparse
import os
import re
import shutil
import subprocess
import sys

# ------------------------------- JS object reader -------------------------------

def parse_i18n(src):
    """Parse `window.i18n = { ... }` into a list of (key, value) pairs.

    Walks the object literal character by character, respecting double-quoted
    strings and JS comments, so values containing '//', ':' or '}' (e.g. URLs)
    are handled correctly. Raises ValueError on anything that would not build a
    clean object in the browser.
    """
    m = re.search(r'window\.i18n\s*=\s*\{', src)
    if not m:
        raise ValueError("file does not assign `window.i18n = { ... }`")
    i, n = m.end(), len(src)

    def skip(i):
        while i < n:
            c = src[i]
            if c in ' \t\r\n,':
                i += 1
            elif c == '/' and i + 1 < n and src[i + 1] == '/':
                while i < n and src[i] != '\n':
                    i += 1
            elif c == '/' and i + 1 < n and src[i + 1] == '*':
                i += 2
                while i + 1 < n and not (src[i] == '*' and src[i + 1] == '/'):
                    i += 1
                i += 2
            else:
                break
        return i

    def read_string(i):
        i += 1  # opening quote
        buf = []
        esc = {'n': '\n', 't': '\t', 'r': '\r', '"': '"', '\\': '\\',
               '/': '/', 'b': '\b', 'f': '\f'}
        while i < n:
            c = src[i]
            if c == '\\':
                if i + 1 >= n:
                    raise ValueError("dangling escape in string")
                nxt = src[i + 1]
                if nxt == 'u':
                    buf.append(chr(int(src[i + 2:i + 6], 16)))
                    i += 6
                    continue
                buf.append(esc.get(nxt, nxt))
                i += 2
                continue
            if c == '"':
                return ''.join(buf), i + 1
            if c == '\n':
                raise ValueError("unescaped newline inside a string (unterminated?)")
            buf.append(c)
            i += 1
        raise ValueError("unterminated string literal")

    pairs = []
    while True:
        i = skip(i)
        if i >= n:
            raise ValueError("reached end of file before the closing '}'")
        if src[i] == '}':
            break
        if src[i] != '"':
            raise ValueError("expected a quoted key, found %r" % src[i])
        key, i = read_string(i)
        i = skip(i)
        if i >= n or src[i] != ':':
            raise ValueError("missing ':' after key %r" % key)
        i = skip(i + 1)
        if i >= n or src[i] != '"':
            raise ValueError("value for key %r is not a string" % key)
        val, i = read_string(i)
        pairs.append((key, val))
    return pairs


def loader_langs(path, varname):
    """Return the language codes listed in a loader's array literal, or None."""
    if not os.path.exists(path):
        return None
    txt = open(path, encoding='utf-8').read()
    m = re.search(varname + r'\s*=\s*\[(.*?)\]', txt, re.S)
    if not m:
        return None
    return [a or b for a, b in re.findall(r"'([^']*)'|\"([^\"]*)\"", m.group(1))]


# ------------------------------- track checker -------------------------------

def check_track(name, lang_dir, loader_path, loader_var, node_ok):
    print("=" * 70)
    print("TRACK: %s   (%s)" % (name, lang_dir))
    print("=" * 70)
    errors, warnings = [], []

    if not os.path.isdir(lang_dir):
        errors.append("lang dir not found: %s" % lang_dir)
        return errors, warnings

    files = sorted(f for f in os.listdir(lang_dir) if f.endswith('.js'))
    codes = [f[:-3] for f in files]

    if 'en' not in codes:
        errors.append("no en.js (source of truth) in %s" % lang_dir)
        return errors, warnings

    parsed = {}
    for code in codes:
        p = os.path.join(lang_dir, code + '.js')
        src = open(p, encoding='utf-8').read()
        try:
            pairs = parse_i18n(src)
        except ValueError as e:
            errors.append("%s.js WOULD BREAK: %s" % (code, e))
            continue
        keys = [k for k, _ in pairs]
        dups = sorted({k for k in keys if keys.count(k) > 1})
        if dups:
            errors.append("%s.js has duplicate keys: %s" % (code, ', '.join(dups)))
        parsed[code] = dict(pairs)

    if 'en' not in parsed:
        return errors, warnings

    en = parsed['en']
    en_keys = set(en)
    print("source en.js: %d keys | %d locale files" % (len(en_keys), len(files)))

    for code in codes:
        if code == 'en' or code not in parsed:
            continue
        ks = set(parsed[code])
        missing = sorted(en_keys - ks)
        extra = sorted(ks - en_keys)
        if missing:
            errors.append("%s.js MISSING %d key(s): %s"
                          % (code, len(missing), ', '.join(missing)))
        if extra:
            warnings.append("%s.js has %d extra key(s) not in en: %s"
                            % (code, len(extra), ', '.join(extra)))
        # soft signal: values identical to English may be untranslated
        same = [k for k in parsed[code] if k in en and parsed[code][k] == en[k]]
        if len(same) > len(en_keys) * 0.6:
            warnings.append("%s.js: %d/%d values identical to English "
                            "(brand names aside, may be untranslated)"
                            % (code, len(same), len(en_keys)))

    # loader list vs files on disk
    listed = loader_langs(loader_path, loader_var)
    if listed is None:
        warnings.append("could not read %s from %s (skipped loader parity)"
                        % (loader_var, loader_path))
    else:
        on_disk = set(codes)
        listed_set = set(listed)
        for c in sorted(listed_set - on_disk):
            errors.append("loader lists '%s' but %s/%s.js does not exist "
                          "(script tag would 404)" % (c, lang_dir, c))
        for c in sorted(on_disk - listed_set):
            errors.append("%s.js exists but '%s' is not in %s "
                          "(unreachable by the loader)" % (c, c, loader_var))
        if not (listed_set - on_disk) and not (on_disk - listed_set):
            print("loader %s: %d codes, matches files on disk" % (loader_var, len(listed_set)))

    # optional exact cross-check with node
    if node_ok:
        bad = node_crosscheck(lang_dir, codes)
        for b in bad:
            errors.append("node eval mismatch: %s" % b)
        if not bad:
            print("node cross-check: all files eval to a window.i18n object")

    return errors, warnings


def app_locales(path):
    """Return the site codes of the app UI languages: the first subtag of each
    <locale android:name="..."/> in locales_config.xml (zh-CN -> zh, ru-RU -> ru),
    which is how app.js reads navigator.language. None if the file is absent."""
    if not os.path.exists(path):
        return None
    txt = open(path, encoding='utf-8').read()
    return sorted({t.split('-')[0].lower()
                   for t in re.findall(r'android:name="([^"]+)"', txt)})


# Site codes that a browser never sends in navigator.language, and the tags that it
# sends for that language. app.js must map each tag to the code (LANG_ALIASES).
BROWSER_TAGS = {'no': ('nb', 'nn')}


def loader_aliases(path):
    """Return the LANG_ALIASES object of app.js as a dict, or None."""
    if not os.path.exists(path):
        return None
    txt = open(path, encoding='utf-8').read()
    m = re.search(r'LANG_ALIASES\s*=\s*\{(.*?)\}', txt, re.S)
    if not m:
        return None
    return dict(re.findall(r"['\"]?(\w+)['\"]?\s*:\s*['\"](\w+)['\"]", m.group(1)))


def check_aliases(loader_path, loader_var):
    """Every alias points to a listed code, and every listed code that a browser
    never sends has an alias for each tag that the browser sends instead."""
    errors = []
    listed = set(loader_langs(loader_path, loader_var) or [])
    aliases = loader_aliases(loader_path)
    if aliases is None:
        aliases = {}
    for src, dst in sorted(aliases.items()):
        if dst not in listed:
            errors.append("LANG_ALIASES maps '%s' to '%s', which is not in %s"
                          % (src, dst, loader_var))
        if src in listed:
            errors.append("LANG_ALIASES maps '%s', but '%s' has its own file "
                          "(the alias hides it)" % (src, src))
    for code, tags in sorted(BROWSER_TAGS.items()):
        if code not in listed:
            continue
        for t in tags:
            if aliases.get(t) != code:
                errors.append("browsers send '%s' for %s.js, but LANG_ALIASES does not "
                              "map '%s' to '%s' (the box home page shows English)"
                              % (t, code, t, code))
    if not errors:
        print("browser aliases: %d, all point to a listed code" % len(aliases))
    return errors


def check_app_parity(lang_dir, locales_path, loader_path):
    """Every app UI language must have a site locale file, directly or through a
    LANG_ALIASES entry of app.js (the app ships nb; the site file is no.js)."""
    errors = []
    codes = app_locales(locales_path)
    if codes is None:
        return ["app locales file not found: %s" % locales_path]
    on_disk = {f[:-3] for f in os.listdir(lang_dir) if f.endswith('.js')} \
        if os.path.isdir(lang_dir) else set()
    aliases = loader_aliases(loader_path) or {}
    for c in codes:
        if c not in on_disk and aliases.get(c) not in on_disk:
            errors.append("app language '%s' has no %s/%s.js "
                          "(the box home page shows English)" % (c, lang_dir, c))
    if not errors:
        print("app languages: all %d have a site locale file" % len(codes))
    return errors


# App language codes that phones never ask for, and the codes that they ask for instead.
# Android matches the language subtag exactly: values-no is never used for nb-NO.
PHONE_NEVER_ASKS = {'no': 'nb (Bokmal) or nn (Nynorsk)'}


def check_app_folder_codes(res_dir):
    """Each app language folder that a person edits uses a code that phones ask for.
    A generated folder (it starts with the GENERATED header) is a copy for phones that
    still ask for an old code, and is checked by check_generated_variants."""
    errors = []
    for d in sorted(os.listdir(res_dir)):
        path = os.path.join(res_dir, d, 'strings.xml')
        if not d.startswith('values-') or not os.path.isfile(path):
            continue
        q = d[len('values-'):]
        lang = q.split('+')[1] if q.startswith('b+') else q.split('-')[0]
        if lang not in PHONE_NEVER_ASKS:
            continue
        with open(path, encoding='utf-8') as f:
            head = f.read(400)
        if '<!-- GENERATED by ' not in head:
            errors.append("%s: phones never ask for '%s', they ask for %s: move the translation "
                          "to that folder (a phone in this language shows English)"
                          % (d, lang, PHONE_NEVER_ASKS[lang]))
    if not errors:
        print("app language folders: every edited folder uses a code that phones ask for")
    return errors


def check_generated_variants(repo):
    """The generated app language folders are in sync with their source."""
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import gen_locale_variants
    errors, notes = gen_locale_variants.check(repo)
    for n in notes:
        print("  NOTE  " + n)
    if not errors:
        print("generated app languages: %d folders in sync with their source"
              % len(gen_locale_variants.VARIANTS))
    return errors


def node_crosscheck(lang_dir, codes):
    script = (
        "const fs=require('fs');let bad=[];"
        "for(const c of %s){try{const window={};"
        "eval(fs.readFileSync(process.argv[1]+'/'+c+'.js','utf8'));"
        "if(!window.i18n||typeof window.i18n!=='object')bad.push(c+': no window.i18n');"
        "}catch(e){bad.push(c+': '+e.message);}}"
        "console.log(JSON.stringify(bad));" % ('[' + ','.join("'%s'" % c for c in codes) + ']')
    )
    try:
        out = subprocess.run(['node', '-e', script, lang_dir],
                             capture_output=True, text=True, timeout=30)
        import json
        return json.loads(out.stdout.strip() or '[]')
    except Exception as e:
        return []  # best effort


def check_help_manuals(repo):
    """The translated help manuals pass help_l10n.py check --strict."""
    tool = os.path.join(repo, "tools", "docs", "help_l10n.py")
    r = subprocess.run([sys.executable, tool, "check", "--strict"], capture_output=True, text=True,
                       encoding="utf-8")
    if r.returncode == 0:
        print("help manual languages: help_l10n.py check --strict passed")
        return []
    lines = [x for x in r.stderr.splitlines() if " 0 with bad placeholders" not in x]
    return ["help_l10n.py check --strict failed:\n      " + "\n      ".join(lines[-20:])]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--repo', default=os.path.join(os.path.dirname(__file__), '..', '..'))
    args = ap.parse_args()
    repo = os.path.abspath(args.repo)

    tracks = [
        ("index", "static/site/lang",
         "static/site/js/app.js", "supportedLangs"),
    ]
    node_ok = shutil.which('node') is not None

    all_err, all_warn = [], []
    for name, ld, lp, lv in tracks:
        e, w = check_track(name, os.path.join(repo, ld),
                           os.path.join(repo, lp), lv, node_ok)
        for x in w:
            print("  WARN  " + x)
        for x in e:
            print("  ERROR " + x)
        all_err += e
        all_warn += w
        print()

    e = check_app_parity(os.path.join(repo, "static/site/lang"),
                         os.path.join(repo, "controller/app/src/main/res/xml/locales_config.xml"),
                         os.path.join(repo, "static/site/js/app.js"))
    for x in e:
        print("  ERROR " + x)
    all_err += e

    res_dir = os.path.join(repo, "controller/app/src/main/res")
    for e in (check_app_folder_codes(res_dir), check_generated_variants(repo),
              check_help_manuals(repo)):
        for x in e:
            print("  ERROR " + x)
        all_err += e

    e = check_aliases(os.path.join(repo, "static/site/js/app.js"), "supportedLangs")
    for x in e:
        print("  ERROR " + x)
    all_err += e

    print("=" * 70)
    print("SUMMARY: %d error(s), %d warning(s)" % (len(all_err), len(all_warn)))
    if not node_ok:
        print("(node not found: skipped exact browser-engine cross-check)")
    print("=" * 70)
    sys.exit(1 if all_err else 0)


if __name__ == '__main__':
    main()
