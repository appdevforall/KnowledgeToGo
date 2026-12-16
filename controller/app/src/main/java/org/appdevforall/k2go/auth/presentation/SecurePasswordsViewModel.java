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

    private final MutableLiveData<List<String>> waiting = new MutableLiveData<>(null);
    private final MutableLiveData<SecurePasswordsFlow.Finished> finished = new MutableLiveData<>(null);
    private final SecurePasswordsFlow flow;
    private final DashboardUpdateEvents events;

    private SecurePasswordsViewModel(Context app) {
        flow = new SecurePasswordsFlow(new PasswordRepositoryImpl(), this, SecurePasswordsUseCase.minimum());
        events = new DashboardUpdateEvents(app, flow::updateEnded);
    }

    public SecurePasswordsFlow flow() { return flow; }

    /** The services that wait for a dashboard update, or null when nothing waits. A screen that shows a
     *  service reads its state from the box again when the wait ends. */
    public LiveData<List<String>> waiting() { return waiting; }

    /** The end of a wait. Only LibraryActivity takes it ({@link #consumeFinished()}), so one place speaks. */
    public LiveData<SecurePasswordsFlow.Finished> finished() { return finished; }

    public void consumeFinished() { finished.setValue(null); }

    @Override public void onWaiting(List<String> services) { waiting.setValue(services); }

    @Override public void onFinished(SecurePasswordsFlow.Finished f) {
        waiting.setValue(null);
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
