package org.appdevforall.k2go.ui;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * K2GO-669: below Android 15 the IME inset reaches {@link EdgeToEdge#padAllAndIme} only when the
 * window uses adjustResize. Without it the keyboard covers the terminal's extra keys and prompt on
 * Android 7 to 14, so this test fails when the attribute leaves the manifest.
 */
public class TerminalSoftInputModeTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test
    public void terminalActivityUsesAdjustResize() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Document doc = f.newDocumentBuilder().parse(new File("src/main/AndroidManifest.xml"));
        NodeList activities = doc.getElementsByTagName("activity");
        Element terminal = null;
        for (int i = 0; i < activities.getLength(); i++) {
            Element a = (Element) activities.item(i);
            String name = a.getAttributeNS(ANDROID_NS, "name");
            if (".TerminalActivity".equals(name) || "org.appdevforall.k2go.TerminalActivity".equals(name)) {
                terminal = a;
            }
        }
        assertNotNull("TerminalActivity not in the manifest", terminal);
        String mode = terminal.getAttributeNS(ANDROID_NS, "windowSoftInputMode");
        assertTrue("TerminalActivity windowSoftInputMode is '" + mode + "', expected adjustResize",
                mode.contains("adjustResize"));
    }
}
