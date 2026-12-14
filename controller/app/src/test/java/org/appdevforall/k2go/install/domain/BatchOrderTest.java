/*
 * ============================================================================
 * Name        : BatchOrderTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The order rules of one module run: a module before the current one is
 *               finished, and a run with only maps is not a module run.
 * ============================================================================
 */
package org.appdevforall.k2go.install.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class BatchOrderTest {

    private static final List<String> RUN = Arrays.asList("forgejo", "calibreweb", "matomo");

    @Test
    public void moduleBeforeCurrentIsPassed() {
        assertTrue(BatchOrder.passed(RUN, "forgejo", "calibreweb"));
        assertTrue(BatchOrder.passed(RUN, "forgejo", "matomo"));
        assertTrue(BatchOrder.passed(RUN, "calibreweb", "matomo"));
    }

    @Test
    public void currentAndLaterModulesAreNotPassed() {
        assertFalse(BatchOrder.passed(RUN, "calibreweb", "calibreweb"));
        assertFalse(BatchOrder.passed(RUN, "matomo", "calibreweb"));
    }

    @Test
    public void noCurrentModuleMeansNothingIsPassed() {
        assertFalse(BatchOrder.passed(RUN, "forgejo", null));
    }

    @Test
    public void keyOutsideTheRunIsNeverPassed() {
        assertFalse(BatchOrder.passed(RUN, "kiwix", "matomo"));
        assertFalse(BatchOrder.passed(RUN, "forgejo", "kiwix"));
    }

    @Test
    public void emptyOrMissingRunPassesNothing() {
        assertFalse(BatchOrder.passed(Collections.<String>emptyList(), "forgejo", "calibreweb"));
        assertFalse(BatchOrder.passed(null, "forgejo", "calibreweb"));
        assertFalse(BatchOrder.passed(RUN, null, "calibreweb"));
    }

    @Test
    public void runWithAModuleHasAModule() {
        assertTrue(BatchOrder.hasModule(RUN));
        assertTrue(BatchOrder.hasModule(Arrays.asList("maps", "calibreweb")));
    }

    @Test
    public void mapsOnlyOrEmptyRunHasNoModule() {
        assertFalse(BatchOrder.hasModule(Collections.singletonList("maps")));
        assertFalse(BatchOrder.hasModule(Collections.<String>emptyList()));
        assertFalse(BatchOrder.hasModule(null));
        assertFalse(BatchOrder.hasModule(Arrays.asList("", null)));
    }
}
