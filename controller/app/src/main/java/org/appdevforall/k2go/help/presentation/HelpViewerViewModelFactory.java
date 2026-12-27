/*
 * ============================================================================
 * Name        : HelpViewerViewModelFactory.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. Hand-wired Data -> Domain -> Presentation for HelpViewerViewModel.
 * ============================================================================
 */
package org.appdevforall.k2go.help.presentation;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.help.data.BundledHelpManuals;
import org.appdevforall.k2go.help.domain.OpenHelpUseCase;
import org.appdevforall.k2go.util.AppExecutors;

public class HelpViewerViewModelFactory implements ViewModelProvider.Factory {

    private final Context appContext;

    public HelpViewerViewModelFactory(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(HelpViewerViewModel.class)) {
            return (T) new HelpViewerViewModel(
                    new OpenHelpUseCase(new BundledHelpManuals(appContext)), AppExecutors.get().io());
        }
        throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
    }
}
