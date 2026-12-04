/*
 * ============================================================================
 * Name        : LicensesViewModelFactory.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Wires the licenses feature by hand (no DI framework).
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.BuildConfig;
import org.appdevforall.k2go.licenses.data.LicenseRepositoryImpl;
import org.appdevforall.k2go.licenses.domain.GetLicensesUseCase;
import org.appdevforall.k2go.util.AppExecutors;

public class LicensesViewModelFactory implements ViewModelProvider.Factory {

    private final Context appContext;

    public LicensesViewModelFactory(Context context) {
        this.appContext = context.getApplicationContext();
    }

    /** The use case alone, for a screen that needs only one answer (the module detail). */
    public static GetLicensesUseCase useCase(Context context) {
        return new GetLicensesUseCase(new LicenseRepositoryImpl(context), BuildConfig.VERSION_NAME);
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(LicensesViewModel.class)) {
            return (T) new LicensesViewModel(useCase(appContext), AppExecutors.get().io());
        }
        throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
    }
}
