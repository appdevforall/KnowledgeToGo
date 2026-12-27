/*
 * ============================================================================
 * Name        : HelpViewerViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. The entry page of the help viewer, resolved off the main thread.
 * ============================================================================
 */
package org.appdevforall.k2go.help.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.help.domain.HelpTopic;
import org.appdevforall.k2go.help.domain.OpenHelpUseCase;

import java.util.concurrent.Executor;

/**
 * Holds the entry path of the help viewer (K2GO-689). The first open can extract a translated
 * manual, so it runs on the given executor; the path then survives a configuration change.
 */
public class HelpViewerViewModel extends ViewModel {

    private final OpenHelpUseCase openHelp;
    private final Executor executor;
    private final MutableLiveData<String> entryPath = new MutableLiveData<>();
    private boolean started;

    public HelpViewerViewModel(OpenHelpUseCase openHelp, Executor executor) {
        this.openHelp = openHelp;
        this.executor = executor;
    }

    /** The viewer path to load (see {@code HelpEntry.urlPath}); set once. */
    public LiveData<String> entryPath() {
        return entryPath;
    }

    /** Resolve the entry page one time for this screen. */
    public void open(HelpTopic topic, String localeTag) {
        if (started) return;
        started = true;
        executor.execute(() -> entryPath.postValue(openHelp.entryPath(topic, localeTag)));
    }
}
