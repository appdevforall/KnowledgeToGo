// K2GO-689: the one rule for the language of a translated docs site on the box.
//
// A docs root (for example /k2go-docs) lists its languages in <root>/languages.json, written by
// tools/docs/help_l10n.py. The full browser tag wins (pt-BR), then its primary subtag (the part
// before the first hyphen, any length: kok, guz), with the old and alternate codes nb/nn -> no and
// in -> id. k2goDocsLanguage(root) resolves to "<root>/<lang>/", or to null for the English docs.
// Every docs page on the box calls this function; do not copy the rule.
(function () {
    const ALIASES = { nb: 'no', nn: 'no', in: 'id' };
    window.k2goDocsLanguage = function (root) {
        const tag = (navigator.language || "").replace('_', '-').toLowerCase();
        const primary = tag.split('-')[0];
        const wanted = [tag, ALIASES[primary] || primary];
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
