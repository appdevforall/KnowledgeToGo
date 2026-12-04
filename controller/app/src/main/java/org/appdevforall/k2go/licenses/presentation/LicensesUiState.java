/*
 * ============================================================================
 * Name        : LicensesUiState.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. What the licenses screens show.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import org.appdevforall.k2go.licenses.domain.LicenseEntry;
import org.appdevforall.k2go.licenses.domain.LicenseSection;

import java.util.Collections;
import java.util.List;

/** Immutable. */
public final class LicensesUiState {

    public enum Status { LOADING, READY, FAILED }

    public final Status status;
    public final List<LicenseSection> sections;

    private LicensesUiState(Status status, List<LicenseSection> sections) {
        this.status = status;
        this.sections = sections;
    }

    static LicensesUiState loading() { return new LicensesUiState(Status.LOADING, Collections.emptyList()); }

    static LicensesUiState failed() { return new LicensesUiState(Status.FAILED, Collections.emptyList()); }

    static LicensesUiState ready(List<LicenseSection> sections) {
        return new LicensesUiState(Status.READY, Collections.unmodifiableList(sections));
    }

    /** The entry with this component id, or null. */
    public LicenseEntry find(String componentId) {
        for (LicenseSection s : sections) {
            for (LicenseEntry e : s.entries()) {
                if (e.component().id().equals(componentId)) return e;
            }
        }
        return null;
    }
}
