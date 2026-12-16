/*
 * ============================================================================
 * Name        : SecurePasswordsViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The one owner of the request "set random passwords", scoped to LibraryActivity so
 *               Home (the reminder) and Settings (the service screen) share it across screen changes and
 *               rotation. The flow rule is SecurePasswordsFlow; this class only holds its state for the UI.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.auth.data.DashboardUpdateEvents;
import org.appdevforall.k2go.auth.data.PasswordRepositoryImpl;
import org.appdevforall.k2go.auth.domain.SecurePasswordsFlow;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;

import java.util.List;

public final class SecurePasswordsViewModel extends ViewModel implements SecurePasswordsFlow.Listener {

    /** What the UI draws while an update runs: which services wait, and who asked. */
    public static final class Updating {
        public final SecurePasswordsFlow.Origin origin;
        public final List<String> services;
        Updating(SecurePasswordsFlow.Origin origin, List<String> services) { this.origin = origin; this.services = services; }
    }

    private final MutableLiveData<Updating> updating = new MutableLiveData<>(null);
    private final MutableLiveData<SecurePasswordsFlow.Finished> finished = new MutableLiveData<>(null);
    private final SecurePasswordsFlow flow;
    private final DashboardUpdateEvents events;

    private SecurePasswordsViewModel(Context app) {
        flow = new SecurePasswordsFlow(new PasswordRepositoryImpl(), this, SecurePasswordsUseCase.minimum());
        events = new DashboardUpdateEvents(app, flow::updateEnded);
    }

    public SecurePasswordsFlow flow() { return flow; }

    /** Non-null while a dashboard update runs for a password request. */
    public LiveData<Updating> updating() { return updating; }

    /** The last result, until the screen that owns it calls {@link #consumeFinished()}. */
    public LiveData<SecurePasswordsFlow.Finished> finished() { return finished; }

    public void consumeFinished() { finished.setValue(null); }

    @Override public void onUpdating(@NonNull SecurePasswordsFlow.Origin origin, @NonNull List<String> services) {
        finished.setValue(null);
        updating.setValue(new Updating(origin, services));
    }

    @Override public void onFinished(@Nullable SecurePasswordsFlow.Finished f) {
        updating.setValue(null);
        finished.setValue(f);
    }

    @Override protected void onCleared() { events.close(); }

    public static SecurePasswordsViewModel of(@NonNull androidx.fragment.app.FragmentActivity act) {
        return new ViewModelProvider(act, new Factory(act.getApplicationContext())).get(SecurePasswordsViewModel.class);
    }

    private static final class Factory implements ViewModelProvider.Factory {
        private final Context app;
        Factory(Context app) { this.app = app; }

        @NonNull @Override @SuppressWarnings("unchecked")
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(SecurePasswordsViewModel.class)) return (T) new SecurePasswordsViewModel(app);
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
