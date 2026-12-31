/*
 * ============================================================================
 * Name        : InstalledZims.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. The last read of the ZIM files on the box, for the
 *               Get more screens. In memory only; the box is the source.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.presentation;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.appdevforall.k2go.installed.data.KiwixInstalledSource;
import org.appdevforall.k2go.installed.domain.InstalledContentSource;
import org.appdevforall.k2go.installed.domain.InstalledSet;
import org.appdevforall.k2go.system.data.SystemFactsReader;
import org.appdevforall.k2go.util.AppExecutors;

/**
 * Lifecycle: the only writer is {@link #refresh}, which reads the box. Each Get more screen calls
 * it when it comes to the front, and draws its rows only when the answer of that read is here
 * ({@link Snapshot#seq} at least the number that {@code refresh} gave), so a row never shows
 * "not installed" first and then changes. Nothing is on disk: after a process death the next
 * screen reads the box again (one read, 0.02 to 0.05 s on the slow phones, K2GO-678 evidence).
 */
public final class InstalledZims {

    /** One answer of the box, with the number of the read that gave it. */
    public static final class Snapshot {
        public final InstalledSet set;
        public final int seq;

        Snapshot(InstalledSet set, int seq) {
            this.set = set;
            this.seq = seq;
        }
    }

    private static final InstalledZims INSTANCE = new InstalledZims(new KiwixInstalledSource());

    public static InstalledZims get() {
        return INSTANCE;
    }

    private final InstalledContentSource source;
    private final MutableLiveData<Snapshot> state = new MutableLiveData<>();
    private int nextSeq = 0;
    private int postedSeq = 0;

    InstalledZims(InstalledContentSource source) {
        this.source = source;
    }

    public LiveData<Snapshot> state() {
        return state;
    }

    /**
     * Reads the box again.
     *
     * @param newSystem true in a setup wizard: the content is new or replaced, so nothing counts
     *                  as installed and the box is not asked
     * @return the number of this read; draw only a snapshot with this number or a later one
     */
    public synchronized int refresh(Context ctx, boolean newSystem) {
        final int seq = ++nextSeq;
        final Context app = ctx.getApplicationContext();
        AppExecutors.get().io().execute(() -> {
            InstalledSet set;
            if (newSystem || !SystemFactsReader.read(app).isInstalled()) {
                set = InstalledSet.empty();
            } else {
                set = source.read();
            }
            post(set, seq);
        });
        return seq;
    }

    private synchronized void post(InstalledSet set, int seq) {
        // Two reads can end out of order: an older answer never replaces a newer one.
        if (seq <= postedSeq) return;
        postedSeq = seq;
        state.postValue(new Snapshot(set, seq));
    }
}
