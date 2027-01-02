package org.appdevforall.k2go.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * K2GO-700: on targetSdk 35 (Android 15+) a full-screen window draws under the system bars unless
 * its owner applies the insets. Floating windows (alert dialogs) are not affected. Each kind of
 * full-screen window that can reach the bottom edge has one owner, and the owner keeps the insets. This test fails when new code opens such a window outside its owner, so a
 * new screen or sheet cannot skip the rule without a review. Check a new owner on a tablet with the
 * bar at the bottom, in 3-button and gesture navigation, before it joins a list here.
 */
public class WindowInsetOwnersTest {

    /** An optional package before a class name, as in {@code new com.example.Foo(}. */
    private static final String Q = "(?:[a-z][\\w]*\\.)*";

    private static final Path SRC = Paths.get("src/main/java/org/appdevforall/k2go");

    /** Activities that apply their own insets: EdgeToEdgeCallbacks skips them. */
    private static final List<String> SELF_MANAGED = Arrays.asList(
            "SplashActivity.java",                       // full screen by design
            "redesign/HelpViewerActivity.java",          // layout uses fitsSystemWindows
            "redesign/LibraryActivity.java",             // pads its shell and content column
            "screensaver/presentation/ScreensaverActivity.java");  // full screen by design

    @Test
    public void bottomSheetsGoThroughK2GoBottomSheet() throws IOException {
        assertEquals(List.of("redesign/K2GoBottomSheet.java"), filesMatching("new\\s+" + Q + "BottomSheetDialog\\s*\\("));
        assertEquals(List.of(), filesMatching("extends\\s+" + Q + "(BottomSheetDialog|BottomSheetDialogFragment)\\b"));
    }

    @Test
    public void k2goBottomSheetAppliesTheBarInsets() throws IOException {
        String src = read("redesign/K2GoBottomSheet.java");
        assertTrue("K2GoBottomSheet must pad its container for the system bars",
                src.contains("EdgeToEdge.padAllAndConsume("));
    }

    @Test
    public void popupWindowsGoThroughTheTooltipManager() throws IOException {
        assertEquals(List.of("help/TooltipManager.java"),
                filesMatching("new\\s+" + Q + "(PopupWindow|ListPopupWindow|PopupMenu)\\s*\\("));
        assertEquals(List.of(), filesMatching("extends\\s+" + Q + "(PopupWindow|ListPopupWindow|PopupMenu)\\b"));
    }

    /** Alert dialogs float, so they may be built anywhere. A plain or full-screen dialog has no owner yet. */
    @Test
    public void noFullScreenDialogs() throws IOException {
        assertEquals(List.of(), filesMatching("new\\s+" + Q + "(Dialog|AppCompatDialog|ComponentDialog)\\s*\\("));
        assertEquals(List.of(), filesMatching(
                "extends\\s+" + Q + "(Dialog|AppCompatDialog|ComponentDialog|DialogFragment|AppCompatDialogFragment)\\b"));
    }

    @Test
    public void selfManagedActivitiesAreKnown() throws IOException {
        List<String> found = filesMatching("implements[^{]*\\bSelfManaged\\b");
        assertEquals("A new self-managed activity must apply its own insets; add it here after a device check",
                new TreeSet<>(SELF_MANAGED), new TreeSet<>(found));
    }

    private static List<String> filesMatching(String regex) throws IOException {
        Pattern p = Pattern.compile(regex);
        List<String> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SRC)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).collect(Collectors.toList())) {
                if (p.matcher(new String(Files.readAllBytes(f), StandardCharsets.UTF_8)).find()) {
                    out.add(SRC.relativize(f).toString().replace('\\', '/'));
                }
            }
        }
        out.sort(null);
        return out;
    }

    private static String read(String rel) throws IOException {
        return new String(Files.readAllBytes(SRC.resolve(rel)), StandardCharsets.UTF_8);
    }
}
