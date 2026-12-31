/*
 * ============================================================================
 * Name        : ZimPresence.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. The one rule for "is this catalog ZIM on the device":
 *               the exact file, an other version of the same line, or neither.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A ZIM file name is {@code <creator>_<lang>_<flavour>_<date>.zim}. The line is the name without
 * its date; the date is the version (YYYY-MM or YYYY-MM-DD, so text order is time order).
 *
 * <p>Immutable. Pure JVM.
 */
public final class ZimPresence {

    public enum State {
        /** The box did not answer: show the row as it is, with a screen note. */
        UNKNOWN,
        /** Not on the device. Other versions of the line can be there ({@link #otherVersions()}). */
        ABSENT,
        /** This exact file is on the device. */
        ON_DEVICE,
        /** A newer version of the line is on the device: this older file is not offered. */
        NEWER_ON_DEVICE
    }

    private static final Pattern NAME = Pattern.compile("^(.+)_(\\d{4}-\\d{2}(?:-\\d{2})?)\\.zim$");

    private final State state;
    private final List<InstalledSet.Item> otherVersions;

    private ZimPresence(State state, List<InstalledSet.Item> otherVersions) {
        this.state = state;
        this.otherVersions = otherVersions;
    }

    /** The line of a file name (the name without its date), or null when it is not a dated ZIM name. */
    public static String lineOf(String file) {
        Matcher m = file == null ? null : NAME.matcher(file);
        return m != null && m.matches() ? m.group(1) : null;
    }

    /** The date of a file name ("2026-11"), or null when it is not a dated ZIM name. */
    public static String versionOf(String file) {
        Matcher m = file == null ? null : NAME.matcher(file);
        return m != null && m.matches() ? m.group(2) : null;
    }

    /**
     * @param catalogFile the catalog file name of a row, for example "wikipedia_es_all_maxi_2027-01.zim"
     * @param installed   the last read of the box
     */
    public static ZimPresence of(String catalogFile, InstalledSet installed) {
        if (installed == null || !installed.isKnown()) {
            return new ZimPresence(State.UNKNOWN, Collections.emptyList());
        }
        String line = lineOf(catalogFile);
        String version = versionOf(catalogFile);
        boolean exact = false;
        boolean newer = false;
        List<InstalledSet.Item> others = new ArrayList<>();
        for (InstalledSet.Item item : installed.items()) {
            if (item.name.equals(catalogFile)) {
                exact = true;
            } else if (line != null && line.equals(lineOf(item.name))) {
                others.add(item);
                if (versionOf(item.name).compareTo(version) > 0) {
                    newer = true;
                }
            }
        }
        // Newest first, so the sub-rows read from the newest version down.
        others.sort((a, b) -> versionOf(b.name).compareTo(versionOf(a.name)));
        State s = exact ? State.ON_DEVICE : newer ? State.NEWER_ON_DEVICE : State.ABSENT;
        return new ZimPresence(s, Collections.unmodifiableList(others));
    }

    public State state() {
        return state;
    }

    /** Files of the same line on the device, other than this one, newest first. */
    public List<InstalledSet.Item> otherVersions() {
        return otherVersions;
    }

    /** The user can pick the catalog file: it is not on the device, and nothing newer of it is. */
    public boolean canPick() {
        return state == State.ABSENT || state == State.UNKNOWN;
    }
}
