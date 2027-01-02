package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * K2GO-668: a module has one icon. The card of a module in the app (Module management, the module
 * screen, the Home sheets) and its card on the box home page (the page that Connect shares) draw the
 * same glyph, so a user who is told "look for this icon" finds it in both places. The test compares
 * the path of each app drawable with the path of the site card; only the way the numbers are written
 * can differ.
 */
public class ModuleIconSiteMatchTest {

    private static final String SITE = "../../static/site/index.html";
    private static final String DRAWABLES = "src/main/res/drawable/";

    /** Site card class (card-<key>) to the app drawable of the same module. */
    private static Map<String, String> pairs() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("books", "ic_card_book");
        m.put("code", "ic_card_code");
        m.put("code-addons", "ic_card_addons");
        m.put("code-assets", "ic_card_assets");
        m.put("phyphox", "ic_card_phyphox");
        m.put("forgejo", "ic_card_forgejo");
        m.put("kiwix", "ic_card_wikipedia");
        m.put("kolibri", "ic_card_courses");
        m.put("maps", "ic_card_maps");
        m.put("matomo", "ic_card_matomo");
        return m;
    }

    @Test
    public void everyModuleCardUsesTheIconOfItsSiteCard() throws IOException {
        String html = read(SITE);
        for (Map.Entry<String, String> e : pairs().entrySet()) {
            Matcher card = Pattern.compile("class=\"card card-" + Pattern.quote(e.getKey())
                    + "[\" ][^>]*>\\s*<svg[^>]*>(.*?)</svg>", Pattern.DOTALL).matcher(html);
            assertTrue("no card-" + e.getKey() + " with an icon on the site", card.find());
            List<String> site = paths(card.group(1), "\\bd=\"([^\"]+)\"");
            List<String> app = paths(read(DRAWABLES + e.getValue() + ".xml"), "android:pathData=\"([^\"]+)\"");
            assertEquals("the app icon " + e.getValue() + " is not the icon of card-" + e.getKey()
                    + " on the box home page", site, app);
        }
    }

    @Test
    public void numbersWrittenInAnotherWayAreTheSamePath() {
        assertEquals(tokens("M9.4 16.6 4.8 12l.26-.33z"), tokens("M9.4 16.6 4.8 12l0.26-0.33z"));
    }

    private static List<String> paths(String text, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(text);
        while (m.find()) out.add(tokens(m.group(1)));
        return out;
    }

    /** The commands and the numbers of a path, each number in one form ("0.26" and ".26" are equal). */
    static String tokens(String path) {
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("[A-Za-z]|-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE]-?\\d+)?").matcher(path);
        while (m.find()) {
            String t = m.group();
            sb.append(Character.isLetter(t.charAt(0)) ? t : Double.toString(Double.parseDouble(t))).append(' ');
        }
        return sb.toString().trim();
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
