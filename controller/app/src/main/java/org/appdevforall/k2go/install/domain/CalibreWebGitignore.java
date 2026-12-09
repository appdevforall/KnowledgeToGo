/*
 * ============================================================================
 * Name        : CalibreWebGitignore.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-618. The step before the calibre-web runrole that lets the
 *               role's git pull run on a box with the old venv layout. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.install.domain;

/**
 * Fallback for a box whose rootfs has the old calibre-web role: there the venv is in the Calibre-Web
 * checkout itself. Python 3.13 writes its own {@code .gitignore} into a new venv, so in that layout it
 * replaces the tracked {@code .gitignore} of the checkout. The role then runs {@code git pull}, and
 * git stops: "Your local changes to the following files would be overwritten by merge: .gitignore".
 *
 * <p>The app runs the role again when an earlier install did not finish (Retry): the checkout and
 * the venv are there, but the install marker is not. Without this step that Retry always fails.
 *
 * <p>The step restores the tracked {@code .gitignore}, as the migration step of the newer role does.
 * The venv itself does not need the file. The step acts only when {@code pyvenv.cfg} is in the
 * checkout: in the newer layout the venv is in {@code .venv} and the step does nothing.
 *
 * <p>Remove this class when no supported rootfs has the old calibre-web role.
 */
public final class CalibreWebGitignore {

    private CalibreWebGitignore() {}

    /** The module key of Calibre-Web (its role is calibre-web). */
    public static final String MODULE = "calibreweb";

    private static final String CHECKOUT = "/usr/local/calibre-web-py3";

    /** The step to run before the runrole of {@code module}, or null when the module needs none. */
    public static String preStep(String module) {
        if (!MODULE.equals(module)) return null;
        return "if [ -f " + CHECKOUT + "/pyvenv.cfg ]; then git -C " + CHECKOUT
                + " checkout -- .gitignore || true ; fi";
    }
}
