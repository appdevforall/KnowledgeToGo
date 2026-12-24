package org.appdevforall.k2go.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * K2GO-643: the main action of a screen stays on screen with a large font, in landscape and with the
 * keyboard up. The button is in a fixed bar (style Widget.K2Go.ButtonBar) below the scroll part, and
 * all the other content, the header too, is in the scroll part. This test reads every layout file.
 */
public class ButtonBarLayoutTest {

    private static final File RES = new File("src/main/res");
    private static final String BAR = "@style/Widget.K2Go.ButtonBar";

    /**
     * The buttons that scroll with the content. Add a button here only when it belongs to the content
     * (it acts on one part of it). The main action of the screen goes in the bar.
     */
    private static final Map<String, List<String>> SCROLLING_BUTTONS = new TreeMap<>();
    static {
        // Part of the content.
        SCROLLING_BUTTONS.put("activity_k2go_wizard.xml", Arrays.asList("setup_download", "setup_copy"));
        SCROLLING_BUTTONS.put("fragment_k2go_library.xml", Arrays.asList("k2go_home_status_action"));
        SCROLLING_BUTTONS.put("fragment_k2go_zim_preparing.xml",
                Arrays.asList("k2go_zprep_pause", "k2go_zprep_cancel"));
        SCROLLING_BUTTONS.put("fragment_feedback.xml",
                Arrays.asList("feedback_send", "feedback_force_crash", "feedback_more"));
        // Screens that do not have the bar yet.
        SCROLLING_BUTTONS.put("fragment_k2go_backup_job.xml", Arrays.asList("k2go_bj_cancel", "k2go_bj_finish"));
        SCROLLING_BUTTONS.put("fragment_k2go_clone.xml", Arrays.asList("k2go_clone_sharewifi",
                "k2go_clone_advance", "k2go_rcv_scan", "k2go_rcv_skip", "k2go_rcv_confirm_go",
                "k2go_rcv_confirm_cancel"));
        SCROLLING_BUTTONS.put("fragment_k2go_connect.xml", Arrays.asList("k2go_conn_advance", "k2go_conn_finish"));
        SCROLLING_BUTTONS.put("fragment_k2go_content_receive_start.xml",
                Arrays.asList("k2go_cxst_wifi", "k2go_cxst_scan"));
        SCROLLING_BUTTONS.put("fragment_k2go_maps_preparing.xml", Arrays.asList("k2go_prep_run_bg"));
    }

    @Test
    public void noNewButtonScrollsAway() throws Exception {
        Map<String, TreeSet<String>> found = new TreeMap<>();
        for (File f : layouts()) {
            TreeSet<String> ids = new TreeSet<>();
            collectScrollingButtons(parse(f), false, ids);
            if (!ids.isEmpty()) found.put(f.getName(), ids);
        }
        Map<String, TreeSet<String>> expected = new TreeMap<>();
        for (Map.Entry<String, List<String>> e : SCROLLING_BUTTONS.entrySet()) {
            expected.put(e.getKey(), new TreeSet<>(e.getValue()));
        }
        assertEquals("Buttons inside a scroll view changed. Put the main action of the screen in a "
                + BAR + " below the scroll view", expected, found);
    }

    @Test
    public void onlyTheBarIsFixed() throws Exception {
        List<String> wrong = new ArrayList<>();
        int bars = 0;
        for (File f : layouts()) {
            List<Element> found = new ArrayList<>();
            collectBars(parse(f), found);
            for (Element bar : found) {
                bars++;
                if (!hasOnlyScrollPartAbove(bar)) wrong.add(f.getName());
            }
        }
        assertTrue("no layout uses " + BAR, bars > 0);
        assertEquals("fixed views above the scroll part push the bar off a short screen; put them in "
                + "the scroll part", new ArrayList<String>(), wrong);
    }

    @Test
    public void theDialogTextScrolls() throws Exception {
        Element dialog = parse(new File(RES, "layout/dialog_brand.xml"));   // its buttons: the first test
        assertTrue("the message scrolls", insideScroll(byId(dialog, "brand_dialog_message")));
        assertTrue("the content of the caller scrolls", insideScroll(byId(dialog, "brand_dialog_content")));
    }

    /** One view above the bar: a scroll view, or a fragment host, that takes the height that is left. */
    private static boolean hasOnlyScrollPartAbove(Element bar) {
        List<Element> above = new ArrayList<>();
        for (Element e : children((Element) bar.getParentNode())) {
            if (e == bar) break;
            above.add(e);
        }
        if (above.size() != 1) return false;
        Element part = above.get(0);
        boolean host = "@+id/k2go_sp_fraghost".equals(part.getAttribute("android:id"));
        return (isScroll(part) || host)
                && "0dp".equals(part.getAttribute("android:layout_height"))
                && "1".equals(part.getAttribute("android:layout_weight"));
    }

    private static void collectScrollingButtons(Element e, boolean inScroll, TreeSet<String> ids) {
        String tag = simpleName(e);
        if (inScroll && (tag.equals("Button") || tag.equals("MaterialButton"))) {
            ids.add(e.getAttribute("android:id").replaceFirst("^@\\+?id/", ""));
        }
        for (Element c : children(e)) collectScrollingButtons(c, inScroll || isScroll(e), ids);
    }

    private static void collectBars(Element e, List<Element> bars) {
        if (e.getAttribute("style").startsWith(BAR)) bars.add(e);
        for (Element c : children(e)) collectBars(c, bars);
    }

    private static Element byId(Element e, String id) {
        if (e.getAttribute("android:id").equals("@+id/" + id)) return e;
        for (Element c : children(e)) {
            Element found = byId(c, id);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean insideScroll(Element e) {
        for (Node n = e.getParentNode(); n instanceof Element; n = n.getParentNode()) {
            if (isScroll((Element) n)) return true;
        }
        return false;
    }

    private static boolean isScroll(Element e) {
        return simpleName(e).equals("ScrollView") || simpleName(e).equals("NestedScrollView")
                || simpleName(e).equals("BottomFadeScrollView");
    }

    private static String simpleName(Element e) {
        return e.getTagName().substring(e.getTagName().lastIndexOf('.') + 1);
    }

    private static List<Element> children(Element e) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) out.add((Element) n);
        }
        return out;
    }

    private static List<File> layouts() {
        List<File> out = new ArrayList<>();
        File[] dirs = RES.listFiles((d, n) -> n.startsWith("layout"));
        assertTrue("no layouts in " + RES.getAbsolutePath(), dirs != null && dirs.length > 0);
        for (File dir : dirs) {
            File[] files = dir.listFiles((d, n) -> n.endsWith(".xml"));
            if (files != null) out.addAll(Arrays.asList(files));
        }
        return out;
    }

    private static Element parse(File f) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getDocumentElement();
    }
}
