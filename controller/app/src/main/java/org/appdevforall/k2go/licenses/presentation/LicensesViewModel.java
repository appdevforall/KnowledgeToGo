/*
 * ============================================================================
 * Name        : LicensesViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Loads the license sections one time, off the main thread. The list
 *               and the detail screen share it (activity scope), so the detail reads the same data.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.licenses.domain.GetLicensesUseCase;
import org.appdevforall.k2go.licenses.domain.LicenseException;

import java.util.concurrent.Executor;

public class LicensesViewModel extends ViewModel {

    private final GetLicensesUseCase getLicenses;
    private final Executor io;
    private final MutableLiveData<LicensesUiState> state = new MutableLiveData<>();

    LicensesViewModel(GetLicensesUseCase getLicenses, Executor io) {
        this.getLicenses = getLicenses;
        this.io = io;
    }

    public LiveData<LicensesUiState> state() { return state; }

    /** Loads when nothing is loaded or the last load failed. A second call while it loads does nothing. */
    public void load() {
        LicensesUiState now = state.getValue();
        if (now != null && now.status != LicensesUiState.Status.FAILED) return;
        state.setValue(LicensesUiState.loading());
        io.execute(() -> {
            try {
                state.postValue(LicensesUiState.ready(getLicenses.sections()));
            } catch (LicenseException | RuntimeException e) {
                state.postValue(LicensesUiState.failed());
            }
        });
    }
}
