/*
 * ============================================================================
 * Name        : SearchZimCatalogUseCase.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. The one search of the Wikipedia & ZIM content screens: it finds
 *               categories and files of the whole catalog, in every language or in one.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The match rule: every word of the query must occur in the text of the item, in any order.
 * Case and accents do not count ("quimica" finds the word with or without its accent). The text of a
 * category is its title, subtitle and key. The text of a file is its category title and key,
 * its creator and its flavour, with "_" and "-" read as spaces.
 *
 * <p>A category shows only when it has at least one file (in the filter language, when there is
 * a filter), so a search never offers an empty category.
 */
public final class SearchZimCatalogUseCase {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SEPARATORS = Pattern.compile("[_\\-]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private final List<ZimCategory> categories;
    private final List<String> categoryText = new ArrayList<>();
    private final List<ZimFile> files;
    private final List<String> fileText = new ArrayList<>();
    private final Map<String, Integer> filesPerCategory = new HashMap<>();

    public SearchZimCatalogUseCase(ZimCatalogSource source) {
        this.categories = source.categories();
        this.files = source.files();
        Map<String, ZimCategory> byKey = new HashMap<>();
        for (ZimCategory c : categories) {
            byKey.put(c.key, c);
            categoryText.add(normalize(c.title + " " + c.subtitle + " " + c.key));
        }
        for (ZimFile f : files) {
            ZimCategory c = byKey.get(f.category);
            String title = c != null ? c.title : "";
            fileText.add(normalize(title + " " + f.category + " " + f.creator + " " + f.flavour));
            Integer n = filesPerCategory.get(f.category);
            filesPerCategory.put(f.category, n == null ? 1 : n + 1);
        }
    }

    /**
     * @param query     the text that the user typed; blank gives an empty result
     * @param onlyLang  a language code to keep only the files in that language; null for all
     * @param firstLang the user's language: its files come first in the list; may be null
     * @param limit     the maximum number of files to return (the total is always counted)
     */
    public ZimSearchResult search(String query, String onlyLang, String firstLang, int limit) {
        String[] words = words(query);
        if (words.length == 0) {
            return new ZimSearchResult(Collections.<ZimCategory>emptyList(), Collections.<ZimFile>emptyList(), 0);
        }

        List<ZimFile> first = new ArrayList<>();
        List<ZimFile> rest = new ArrayList<>();
        Map<String, Integer> langFiles = new HashMap<>();
        for (int i = 0; i < files.size(); i++) {
            ZimFile f = files.get(i);
            if (onlyLang != null) {
                if (!onlyLang.equals(f.lang)) continue;
                Integer n = langFiles.get(f.category);
                langFiles.put(f.category, n == null ? 1 : n + 1);
            }
            if (!containsAll(fileText.get(i), words)) continue;
            if (firstLang != null && firstLang.equals(f.lang)) first.add(f);
            else rest.add(f);
        }
        first.addAll(rest);
        int total = first.size();
        List<ZimFile> shown = new ArrayList<>(first.subList(0, Math.max(0, Math.min(limit, total))));

        final Map<String, Integer> counts = onlyLang != null ? langFiles : filesPerCategory;
        List<ZimCategory> cats = new ArrayList<>();
        for (int i = 0; i < categories.size(); i++) {
            ZimCategory c = categories.get(i);
            if (count(counts, c.key) == 0) continue;
            if (containsAll(categoryText.get(i), words)) cats.add(c);
        }
        Collections.sort(cats, (a, b) -> Integer.compare(count(counts, b.key), count(counts, a.key)));
        return new ZimSearchResult(cats, shown, total);
    }

    private static int count(Map<String, Integer> counts, String key) {
        Integer n = counts.get(key);
        return n == null ? 0 : n;
    }

    private static boolean containsAll(String text, String[] words) {
        for (String w : words) if (!text.contains(w)) return false;
        return true;
    }

    static String[] words(String query) {
        if (query == null) return new String[0];
        String q = normalize(query).trim();
        return q.isEmpty() ? new String[0] : SPACES.split(q);
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD);
        n = MARKS.matcher(n).replaceAll("");
        n = SEPARATORS.matcher(n).replaceAll(" ");
        return n.toLowerCase(Locale.ROOT);
    }
}
