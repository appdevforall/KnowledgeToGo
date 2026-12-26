/*
 * ============================================================================
 * Name        : KiwixCategories.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4849. The Kiwix ZIM catalog's content categories (project dirs on the
 *               mirror), with display names/subtitles. The set is fixed (matches the mirror's
 *               /zim/ project directories); per-category counts and sizes are data-driven from
 *               KiwixCatalog at runtime. Ordering in the UI is by count (desc), not this list.
 *               K2GO-693: the names and descriptions are strings in strings.xml (brand names
 *               stay as they are in every language).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;

import androidx.annotation.StringRes;

import org.appdevforall.k2go.R;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

public final class KiwixCategories {
    private KiwixCategories() {}

    public static final class Category {
        public final String key;          // mirror project dir AND filename prefix (e.g. "stack_exchange")
        final String brand;               // a name that is the same in every language, or null
        @StringRes final int titleRes;    // the name in the app language when there is no brand
        @StringRes final int subtitleRes; // one-line description
        Category(String key, String brand, @StringRes int subtitleRes) {
            this(key, brand, 0, subtitleRes);
        }
        Category(String key, @StringRes int titleRes, @StringRes int subtitleRes) {
            this(key, null, titleRes, subtitleRes);
        }
        private Category(String key, String brand, @StringRes int titleRes, @StringRes int subtitleRes) {
            this.key = key; this.brand = brand; this.titleRes = titleRes; this.subtitleRes = subtitleRes;
        }
    }

    /** All 23 project directories under the mirror's /zim/, plus "medicine" (ZimCategoryRule: the
     *  medical references from several of those directories). Empty ones (0 files for the chosen
     *  language) are shown disabled in the UI, never hidden. */
    public static final Category[] ALL = {
            new Category("wikipedia",      "Wikipedia",      R.string.k2go_zim_cat_sub_wikipedia),
            new Category("medicine",       R.string.k2go_zim_cat_title_medicine, R.string.k2go_zim_cat_sub_medicine),
            new Category("ted",            R.string.k2go_zim_cat_title_ted, R.string.k2go_zim_cat_sub_ted),
            new Category("devdocs",        "Dev docs",       R.string.k2go_zim_cat_sub_devdocs),
            new Category("videos",         R.string.k2go_zim_cat_title_videos, R.string.k2go_zim_cat_sub_videos),
            new Category("stack_exchange", "Stack Exchange", R.string.k2go_zim_cat_sub_stack_exchange),
            new Category("other",          R.string.k2go_zim_cat_title_other, R.string.k2go_zim_cat_sub_other),
            new Category("wikibooks",      "Wikibooks",      R.string.k2go_zim_cat_sub_wikibooks),
            new Category("wiktionary",     "Wiktionary",     R.string.k2go_zim_cat_sub_wiktionary),
            new Category("wikiquote",      "Wikiquote",      R.string.k2go_zim_cat_sub_wikiquote),
            new Category("wikisource",     "Wikisource",     R.string.k2go_zim_cat_sub_wikisource),
            new Category("phet",           "PhET",           R.string.k2go_zim_cat_sub_phet),
            new Category("gutenberg",      "Gutenberg",      R.string.k2go_zim_cat_sub_gutenberg),
            new Category("maps",           R.string.k2go_zim_cat_title_maps, R.string.k2go_zim_cat_sub_maps),
            new Category("zimit",          "Zimit",          R.string.k2go_zim_cat_sub_zimit),
            new Category("wikivoyage",     "Wikivoyage",     R.string.k2go_zim_cat_sub_wikivoyage),
            new Category("freecodecamp",   "freeCodeCamp",   R.string.k2go_zim_cat_sub_freecodecamp),
            new Category("wikiversity",    "Wikiversity",    R.string.k2go_zim_cat_sub_wikiversity),
            new Category("vikidia",        "Vikidia",        R.string.k2go_zim_cat_sub_vikidia),
            new Category("ifixit",         "iFixit",         R.string.k2go_zim_cat_sub_ifixit),
            new Category("libretexts",     "LibreTexts",     R.string.k2go_zim_cat_sub_libretexts),
            new Category("mooc",           "MOOC",           R.string.k2go_zim_cat_sub_mooc),
            new Category("psiram",         "Psiram",         R.string.k2go_zim_cat_sub_psiram),
            new Category("wikinews",       "Wikinews",       R.string.k2go_zim_cat_sub_wikinews),
    };

    /**
     * The shown name and description of every category, in the language of one Context. A copy
     * of the strings: it keeps no Context, so a label made now can be shown later.
     */
    public static final class Names {
        private final Map<String, String> titles = new HashMap<>();
        private final Map<String, String> subtitles = new HashMap<>();

        /** @param text a string resource to its text, for example {@code ctx::getString} */
        public Names(IntFunction<String> text) {
            for (Category c : ALL) {
                titles.put(c.key, c.brand != null ? c.brand : text.apply(c.titleRes));
                subtitles.put(c.key, text.apply(c.subtitleRes));
            }
        }

        public static Names of(Context ctx) {
            return new Names(ctx::getString);
        }

        /** The name of a category, or {@code key} itself for a key that is not a category. */
        public String title(String key) {
            String t = titles.get(key);
            return t != null ? t : key;
        }

        /** The description of a category, or "" for a key that is not a category. */
        public String subtitle(String key) {
            String t = subtitles.get(key);
            return t != null ? t : "";
        }
    }
}
