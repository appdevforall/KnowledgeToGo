/*
 * ============================================================================
 * Name        : InstalledChannels.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-679. One read of the Kolibri channels on the box per screen show.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.presentation;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.appdevforall.k2go.kolibri.data.InstalledChannelsSource;
import org.appdevforall.k2go.kolibri.domain.InstalledLibrary;
import org.appdevforall.k2go.system.data.SystemFactsReader;
import org.appdevforall.k2go.util.AppExecutors;

/**
 * K2GO-679: the Kolibri channels on the box, for Get more. The same contract as {@link InstalledZims}:
 * {@link #refresh} is the one writer, a screen draws its rows only when the answer of its own read is
 * here (so a row never flips), and the app keeps no copy between screen shows. It reads through
 * {@link InstalledChannelsSource}, the one Kolibri reader that the Confirm screen also uses.
 */
public final class InstalledChannels {

    public static final class Snapshot {
        public final InstalledLibrary library;
        public final int seq;

        Snapshot(InstalledLibrary library, int seq) {
            this.library = library;
            this.seq = seq;
        }
    }

    private static final InstalledChannels INSTANCE = new InstalledChannels();

    public static InstalledChannels get() {
        return INSTANCE;
    }

    private final MutableLiveData<Snapshot> state = new MutableLiveData<>();
    private int nextSeq = 0;
    private int postedSeq = 0;

    private InstalledChannels() {
    }

    public LiveData<Snapshot> state() {
        return state;
    }

    /** Reads the box again. A new system (or no system) has nothing on it. Returns the read's number. */
    public synchronized int refresh(Context ctx, boolean newSystem) {
        final int seq = ++nextSeq;
        final Context app = ctx.getApplicationContext();
        AppExecutors.get().io().execute(() -> {
            InstalledLibrary lib = newSystem || !SystemFactsReader.read(app).isInstalled()
                    ? InstalledLibrary.empty()
                    : InstalledChannelsSource.read();
            post(lib, seq);
        });
        return seq;
    }

    private synchronized void post(InstalledLibrary lib, int seq) {
        if (seq <= postedSeq) return;
        postedSeq = seq;
        state.postValue(new Snapshot(lib, seq));
    }
}
