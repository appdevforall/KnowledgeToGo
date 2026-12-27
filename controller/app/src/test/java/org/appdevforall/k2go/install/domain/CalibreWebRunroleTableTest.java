package org.appdevforall.k2go.install.domain;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * The calibre-web table moves the bar for the role of the newest rootfs and for the role of the
 * released ones: a box runs the role of its own iiab checkout.
 */
public class CalibreWebRunroleTableTest {

    private static final String SRC = "/usr/local/calibre-web-py3";

    /** The steps that take time, and the last ones, as Ansible prints them (iiab of 2026-12-22). */
    private static final String[] NEWEST_ROLE = {
            "Install packages: imagemagick ffmpeg",
            "K2Go: install packages for 32-bit ARM: libffi-dev quickjs",
            "git clone Calibre-Web (master) from https://github.com/iiab/calibre-web to " + SRC
                    + " (~217 MB initially, ~384+ MB later) -- if " + SRC + " doesn't exist",
            "K2Go: add the local-ingest route to Calibre-Web (fails if the registration no longer fits cps/main.py)",
            "Download Calibre-Web dependencies from 'requirements.txt' into python3 virtual environment " + SRC + "/.venv",
            "K2Go: hide curl_cffi from yt-dlp on 32-bit ARM",
            "Check whether " + SRC + " has the audio/video feature (scripts/lb-wrapper)",
            "Link lb and yt-dlp from " + SRC + "/.venv/bin into /usr/local/bin",
            "Install or upgrade deno (~100 MB) into " + SRC
                    + "/.venv, so yt-dlp can download from YouTube -- on amd64 and arm64",
            "Check /usr/local/bin/deno (a deno the admin put there is kept)",
            "Link deno from " + SRC + "/.venv/bin into /usr/local/bin",
            "WARNING: Deno has no 32-bit armhf build, so YouTube downloads may fail here",
            "Install /etc/systemd/system/calibre-web.service from template",
            "Set config_calibre_dir in newly provisioned app.db to /library/calibre-web",
            "Point the pdsm Calibre-Web wrapper at /library/calibre-web/config/app.db (proot)",
            "Set the Calibre-Web log level to INFO in the new app.db (the shipped app.db is DEBUG, which logs session data)",
            "Enable 'calibre-web' via pdsm (proot)",
            "Restart 'calibre-web' via pdsm (proot)",
            "Restart 'nginx' via pdsm (proot)",
    };

    private static final String[] RELEASED_ROLE = {
            "Install package: imagemagick",
            "git clone Calibre-Web (master) from https://github.com/iiab/calibre-web to " + SRC
                    + " (~217 MB initially, ~384+ MB later) -- if " + SRC + " doesns't exist",
            "If Calibre-Web is being enhanced with audio/video \"books\" too, install/upgrade additional prereqs"
                    + " -- SEE https://github.com/iiab/calibre-web/wiki",
            "Download Calibre-Web dependencies from 'requirements.txt' into python3 virtual environment " + SRC,
            "Install /etc/systemd/system/calibre-web.service from template",
            "Enable 'calibre-web' via pdsm (proot)",
            "Restart 'calibre-web' via pdsm (proot)",
            "Restart 'nginx' via pdsm (proot)",
    };

    @Test
    public void everyStepOfTheNewestRoleMovesTheBar() throws IOException {
        assertEachStepMoves(NEWEST_ROLE);
    }

    @Test
    public void everyStepOfTheReleasedRoleMovesTheBar() throws IOException {
        assertEachStepMoves(RELEASED_ROLE);
    }

    private static void assertEachStepMoves(String[] steps) throws IOException {
        List<String> table = Files.readAllLines(Paths.get("src/main/assets/runrole/calibre-web.txt"),
                StandardCharsets.UTF_8);
        RunroleProgress progress = new RunroleProgress(table);
        for (String step : steps) {
            int before = progress.reached();
            progress.observe("TASK [calibre-web : " + step + "] ***");
            assertTrue(step, progress.reached() > before);
        }
    }
}
