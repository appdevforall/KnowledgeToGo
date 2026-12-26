// K2GO-689: the one rule for the language of a translated docs site on the box.
//
// A docs root (for example /k2go-docs) lists its languages in <root>/languages.json, written by
// tools/docs/help_l10n.py. The full browser tag wins (pt-BR), then the language and its script
// (sr-Latn for sr-Latn-RS), then its primary subtag (the part before the first hyphen, any length:
// kok, guz). The old codes map to the codes that the app ships, as LanguageCodes.appTag does in the
// app (no -> nb, in -> id, iw -> he, ji -> yi); the manual names are those codes. Chinese goes by
// script, as HelpLanguage.pick does in the app: zh-Hant for Hant or TW, HK, MO; else zh-CN.
// k2goDocsLanguage(root) resolves to "<root>/<lang>/", or to null for the English docs.
// Every docs page on the box calls this function; do not copy the rule.
(function () {
    const ALIASES = { no: 'nb', in: 'id', iw: 'he', ji: 'yi' };
    const TRADITIONAL_CHINESE_REGIONS = ['tw', 'hk', 'mo'];
    window.k2goDocsLanguage = function (root) {
        const tag = (navigator.language || "").replace('_', '-').toLowerCase();
        const parts = tag.split('-');
        const primary = parts[0];
        const wanted = [tag];
        if (parts.length > 2 && parts[1].length === 4) wanted.push(primary + '-' + parts[1]);
        if (primary === 'zh') {
            // Chinese: the script of the tag, else the script of its region (as Android does).
            const script = parts.find(p => p.length === 4) ||
                (parts.some(p => TRADITIONAL_CHINESE_REGIONS.includes(p)) ? 'hant' : 'hans');
            wanted.push(script === 'hant' ? 'zh-hant' : 'zh-cn');
        }
        wanted.push(ALIASES[primary] || primary);
        return fetch(root + '/languages.json', { cache: "no-store" })
            .then(r => r.ok ? r.json() : null)
            .then(j => {
                const langs = (j && Array.isArray(j.languages)) ? j.languages : [];
                for (const w of wanted) {
                    const hit = langs.find(l => typeof l === 'string' && l.toLowerCase() === w);
                    if (hit) return root + '/' + hit + '/';
                }
                return null;
            })
            .catch(() => null);
    };
})();
