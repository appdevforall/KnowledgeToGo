// The phyphox page: show static/content/<language>.md, with the version and the file names of
// files/version.json (written by fetch_phyphox.py). An update changes only version.json and the
// files, so the page never needs a new render.

const DEFAULT_LANG = "en";
const RTL_LANGS = ["ar", "fa"];

// The languages are the options of the selector in index.html: one list.
function supportedLangs() {
  const select = document.getElementById("lang-switch");
  return select ? Array.from(select.options).map((o) => o.value) : [DEFAULT_LANG];
}

async function fetchText(path) {
  const res = await fetch(path, { cache: "no-cache" });
  if (!res.ok) throw new Error(`${path}: HTTP ${res.status}`);
  return res.text();
}

function mib(bytes) {
  return (bytes / 1048576).toFixed(1) + " MB";
}

// {{name}} in the text -> the value from version.json. With no version.json, the download links
// point to the files folder, so the browser shows what is there.
function fill(md, info) {
  const values = info
    ? {
        version: info.version,
        apk: "files/" + info.apk.file,
        apk_size: mib(info.apk.size),
        source: "files/" + info.source.file,
        source_size: mib(info.source.size),
      }
    : { version: "?", apk: "files/", apk_size: "?", source: "files/", source_size: "?" };
  return md.replace(/\{\{(\w+)\}\}/g, (all, key) => (key in values ? values[key] : all));
}

async function render(lang) {
  const langs = supportedLangs();
  const target = langs.includes(lang) ? lang : DEFAULT_LANG;
  let md;
  try {
    md = await fetchText(`static/content/${target}.md`);
  } catch (e) {
    md = await fetchText(`static/content/${DEFAULT_LANG}.md`);
  }
  let info = null;
  try {
    info = JSON.parse(await fetchText("files/version.json"));
  } catch (e) {
    console.warn("phyphox: no version.json", e);
  }
  document.getElementById("content").innerHTML = marked.parse(fill(md, info));
  document.documentElement.lang = target;
  document.documentElement.dir = RTL_LANGS.includes(target) ? "rtl" : "ltr";
  const select = document.getElementById("lang-switch");
  if (select) select.value = target;
}

// Stored choice, else the language of the browser, else English. The key is the one that the
// Code on the Go page uses, so one choice serves both pages.
function initialLang() {
  const langs = supportedLangs();
  try {
    const stored = window.localStorage.getItem("minisite_lang");
    if (stored && langs.includes(stored)) return stored;
  } catch (e) {
    // Storage can be off (private mode).
  }
  // The page uses the language codes of the box home page (no for Norwegian), not the app codes
  // of the docs sites (js/docs-lang.js). Take the primary subtag of the browser language, of any
  // length: a 2-letter cut opens Korean for Konkani (kok).
  const primary = (navigator.language || "").toLowerCase().split(/[-_]/)[0];
  const alias = { nb: "no", nn: "no", in: "id" };
  const browser = alias[primary] || primary;
  return langs.includes(browser) ? browser : DEFAULT_LANG;
}

document.addEventListener("DOMContentLoaded", () => {
  const select = document.getElementById("lang-switch");
  select.addEventListener("change", (ev) => {
    try {
      window.localStorage.setItem("minisite_lang", ev.target.value);
    } catch (e) {
      // Storage can be off (private mode).
    }
    render(ev.target.value);
  });
  render(initialLang());
});
