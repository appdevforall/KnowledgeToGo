package org.appdevforall.k2go.install.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CalibreWebGitignoreTest {

    @Test
    public void calibreWeb_restoresTheGitignoreOnlyInTheOldLayout() {
        assertEquals("if [ -f /usr/local/calibre-web-py3/pyvenv.cfg ]; then git -C /usr/local/calibre-web-py3"
                        + " checkout -- .gitignore || true ; fi",
                CalibreWebGitignore.preStep("calibreweb"));
    }

    @Test
    public void otherModules_haveNoStep() {
        assertNull(CalibreWebGitignore.preStep("kolibri"));
        assertNull(CalibreWebGitignore.preStep("calibre-web"));   // the role name, not the module key
        assertNull(CalibreWebGitignore.preStep(null));
    }
}
