/*
 * ============================================================================
 * Name        : ForgejoReposViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. Asks the box what K2Go can do with the Forgejo repos. One request at a
 *               time: it costs a password check in the box (9 s on a slow phone), so a screen that
 *               is created again (rotation, theme) waits for the same answer.
 * ============================================================================
 */
package org.appdevforall.k2go.forgejo.presentation;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.forgejo.data.ForgejoStatusClient;
import org.appdevforall.k2go.forgejo.domain.RepoOffer;
import org.appdevforall.k2go.util.AppExecutors;

public final class ForgejoReposViewModel extends ViewModel {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final MutableLiveData<RepoOffer> offer = new MutableLiveData<>();
    private boolean asking;   // main thread only

    /** Null = waiting for the box. */
    @NonNull
    public LiveData<RepoOffer> offer() { return offer; }

    /** Main thread. Asks again on each new view of the screen, but never two times at once. */
    public void ask() {
        if (asking) return;
        asking = true;
        offer.setValue(null);
        AppExecutors.get().io().execute(() -> {
            final RepoOffer answer = new ForgejoStatusClient().fetch();
            main.post(() -> {
                asking = false;
                offer.setValue(answer);
            });
        });
    }
}
