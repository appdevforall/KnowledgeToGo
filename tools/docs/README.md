# tools/docs -- help/manual build

The in-app manual (K2GO-406) is a Help&Manual "webhelp" export. The docs team hands us a
`.zip`; we ship a cleaned static copy.

## Pipeline

1. Drop the new export under `static/k2go-docs/`, named `K2Go-webhelp*.zip` (the exact tail
   may change; the script matches the glob). It is gitignored -- the source zip is never
   committed; the unpacked `content/` is.
2. Run the deterministic cleaner:

   ```
   tools/docs/build-help-docs.sh
   ```

   It auto-locates the newest `K2Go-webhelp*.zip` (fallback `K2Go-help*.zip`) under
   `static/`, unzips it, strips the cruft a static WebView never uses (ASP.NET `*.aspx`
   server pages + `oldfavicon.ico`), and rebuilds `static/k2go-docs/content/`
   (`index.html` at the root of `content/`). Idempotent. The module infra at
   `static/k2go-docs/` root (`README.md`, `k2go-docs-nginx.conf`) is left untouched.
   It then applies the text fixes of `static/k2go-docs/source-fixes.json`
   (`apply_source_fixes.py`, K2GO-689): wrong text in the export that must not wait for a new
   zip, and must not go into every translation. Each fix is one exact replacement with its
   reason. A fix that finds nothing prints STALE: the export has the correction (remove the
   fix) or the text changed (update it). Tell the docs team about each fix.
3. Review the diff and commit `static/k2go-docs/content/`.
4. Refresh the translations (K2GO-689):

   ```
   python3 tools/docs/help_l10n.py extract   # static/k2go-docs/l10n/help-manual.pot
   python3 tools/docs/help_l10n.py update    # merge it into each <lang>.po
   python3 tools/docs/help_l10n.py check     # coverage and placeholders per language
   ```

   Translate the new or changed entries in each `<lang>.po`, then commit the `l10n/` folder.

## Translations (K2GO-689)

English is the one source. `help_l10n.py` (Python stdlib only) cuts the text of each page into
segments; inline markup shows as numbered placeholders (`<1>bold</1>`, `<2/>`) that the
translation must keep. A missing translation, or one with wrong placeholders, stays English.
Only the text files are translated (the pages, `jstopics/*.js`, `js/hmcontent.js`); the skin
(css, js, images) stays English and shared. The search and keyword index stay English.

- **APK:** the Gradle task `buildHelpL10n` writes one `assets/help-l10n/<lang>.tar.xz` per
  `<lang>.po` (about 50 KiB). The app extracts the language of the user on first use (about
  0.7 MB in app storage, one language at a time) and serves it under `/help/<lang>/`, with the
  English file as the fallback for each path (`help/data/BundledHelpManuals`, `HelpPathHandler`).
- **Box:** the deploy step in `iiab-android` runs `help_l10n.py build --site-dir`: one
  `/k2go-docs/<lang>/` folder with the translated pages and links to the English skin, plus
  `/k2go-docs/languages.json`. `static/site/js/docs-lang.js` (`k2goDocsLanguage(root)`) is the one
  box rule that picks the folder for the browser language; another docs root on the box calls it.

To add a language: copy the header entry of `l10n/es.po` to `l10n/<lang>.po` and change its
`Language:` line, run `help_l10n.py update` (it fills the file with empty entries), translate,
and run `help_l10n.py check --strict`. `<lang>` is the language tag, not the Android folder name:
`ru` for `values-ru-rRU`, `id` for `values-in`, `nb` for Norwegian. These are the codes that the
app ships (`applang/domain/LanguageCodes.appTag`); the app and the box map the old codes `in`, `iw`,
`ji` and `no` to them. Use the exact words of the app strings of that language for each screen and
button that the manual names. One language is one commit.

Latin Serbian (`sr-Latn`) and Norwegian Nynorsk (`nn`) have no PO file, as in the app strings
(K2GO-693). The build makes `sr-Latn` from `l10n/sr.po` with the Cyrillic -> Latin letter map
(`sr_latin` in `tools/i18n/gen_locale_variants.py`), and `nn` as a copy of `l10n/nb.po`. Fix the
text in the source PO file; the derived manual gets the fix.

Traditional Chinese (`zh-Hant`) is generated from `l10n/zh-CN.po` with OpenCC `s2tw`, the
converter of the app strings. The file `l10n/zh-Hant.po` is committed, so the build needs no
OpenCC. Do not edit it: fix `l10n/zh-CN.po`, then run `help_l10n.py generate` (it needs OpenCC at
the version of `tools/i18n/requirements.txt`). `check` fails when `zh-Hant.po` is stale or was
edited by hand. A Chinese locale with no script takes the script of its region: TW, HK and MO get
`zh-Hant`, the others get the Simplified manual `zh-CN` (`HelpLanguage` in the app,
`docs-lang.js` on the box).

A right-to-left language (`RTL_LANGUAGES` in `help_l10n.py`: Arabic, Persian and others) gets the
text direction of the topic, the page header and the contents, not of the Help+Manual layout. The
build also mirrors the inline styles of its pages (left and right swap), because the export
indents lists and places bullets with left margins. The other languages are not changed.

## Where it goes from here

- **APK (K2GO-406):** a Gradle step copies `static/k2go-docs/content/` into the app's assets,
  and the in-app viewer serves it via `WebViewAssetLoader`.
- **Rootfs:** the same `static/k2go-docs/content/` is copied into the box web root and served
  by nginx at `/k2go-docs/` (see `k2go-docs-nginx.conf`); the translations go next to it.

The cleanup rule lives in `build-help-docs.sh` (the `CRUFT_GLOBS` list) so it is one
committed decision, not a per-drop judgement call.
