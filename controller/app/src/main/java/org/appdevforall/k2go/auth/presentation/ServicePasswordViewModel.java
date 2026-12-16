/*
 * ============================================================================
 * Name        : ServicePasswordViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-552. State of the Settings > Authentication screen of one service: the live
 *               password state, a running request, and the last result to show.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.auth.data.PasswordRepositoryImpl;
import org.appdevforall.k2go.auth.domain.PasswordRepository;
import org.appdevforall.k2go.auth.domain.PasswordState;

public class ServicePasswordViewModel extends ViewModel {

    /** The result line under the forms. */
    public enum Result {
        NONE, LOAD_FAILED, NOT_SAME, CHANGED, CHANGED_UNVERIFIED, RESET_DONE, RESET_UNVERIFIED, REPAIRED, REPAIRED_UNVERIFIED,
        RANDOMIZED, RANDOMIZED_UNVERIFIED,
        WEAK_PASSWORD, MISMATCH, BUSY, UNREACHABLE, REJECTED, NOT_GENERATED, FAILED,
        /** K2GO-658: the dashboard update ended but the box is still below the minimum version. */
        UPDATE_NOT_REACHED
    }

    public static final class UiState {
        /** null while the first status check runs. */
        @Nullable public final PasswordState state;
        public final boolean busy;
        public final Result result;
        /** The password currently shown to the user, or null when hidden (K2GO-649). */
        @Nullable public final String revealed;

        UiState(@Nullable PasswordState state, boolean busy, Result result, @Nullable String revealed) {
            this.state = state;
            this.busy = busy;
            this.result = result;
            this.revealed = revealed;
        }
    }

    private final PasswordRepository repo;
    private final String service;
    private final MutableLiveData<UiState> ui = new MutableLiveData<>(new UiState(null, true, Result.NONE, null));

    ServicePasswordViewModel(PasswordRepository repo, String service) {
        this.repo = repo;
        this.service = service;
        load();
    }

    public LiveData<UiState> ui() { return ui; }

    private UiState now() { return ui.getValue(); }

    private void post(@Nullable PasswordState state, boolean busy, Result result, @Nullable String revealed) {
        ui.setValue(new UiState(state, busy, result, revealed));
    }

    /** Checks the state again, keeps {@code result} on screen, and sets the shown value (or null). */
    private void reload(Result result, @Nullable String revealed) {
        post(now().state, true, result, revealed);
        repo.status(service, new PasswordRepository.Callback<PasswordState>() {
            @Override public void onResult(PasswordState s) { post(s, false, result, revealed); }
            @Override public void onFailure(PasswordRepository.Failure f) {
                post(now().state, false, result == Result.NONE ? Result.LOAD_FAILED : result, revealed);
            }
        });
    }

    public void load() { reload(Result.NONE, null); }

    private PasswordRepository.Callback<Boolean> done(Result verified, Result unverified) {
        return new PasswordRepository.Callback<Boolean>() {
            @Override public void onResult(Boolean ok) { reload(Boolean.TRUE.equals(ok) ? verified : unverified, null); }
            @Override public void onFailure(PasswordRepository.Failure f) { reload(resultOf(f), null); }
        };
    }

    public void change(String newPassword, String confirm) {
        if (now().busy) return;
        if (!newPassword.equals(confirm)) { post(now().state, false, Result.NOT_SAME, null); return; }
        post(now().state, true, Result.NONE, null);
        repo.change(service, newPassword, done(Result.CHANGED, Result.CHANGED_UNVERIFIED));
    }

    public void reset() {
        if (now().busy) return;
        post(now().state, true, Result.NONE, null);
        repo.reset(service, done(Result.RESET_DONE, Result.RESET_UNVERIFIED));
    }

    public void repair(String username, String password) {
        if (now().busy) return;
        post(now().state, true, Result.NONE, null);
        repo.repair(service, username, password, done(Result.REPAIRED, Result.REPAIRED_UNVERIFIED));
    }

    /** Sets a strong random password. On success the new value is shown (verified in sync);
     *  otherwise the result says "verifying" and the value stays hidden until the next reveal. */
    public void randomize() {
        if (now().busy) return;
        post(now().state, true, Result.NONE, null);
        repo.randomize(service, new PasswordRepository.Callback<PasswordRepository.RandomizeResult>() {
            @Override public void onResult(PasswordRepository.RandomizeResult r) {
                reload(r.verified ? Result.RANDOMIZED : Result.RANDOMIZED_UNVERIFIED, r.verified ? r.password : null);
            }
            @Override public void onFailure(PasswordRepository.Failure f) { reload(resultOf(f), null); }
        });
    }

    /** K2GO-658: a request that waited for a dashboard update ended. The box did the work; read its state again. */
    public void afterUpdate(boolean confirmed) { reload(confirmed ? Result.RANDOMIZED : Result.FAILED, null); }

    /** K2GO-658: the update ended, but the version is still below the minimum. */
    public void updateNotReached() { post(now().state, false, Result.UPDATE_NOT_REACHED, null); }

    /** Shows the stored password when the box allows it (app-generated and in sync). */
    public void reveal() {
        if (now().busy) return;
        post(now().state, true, now().result, now().revealed);
        repo.reveal(service, new PasswordRepository.Callback<String>() {
            @Override public void onResult(String pw) { post(now().state, false, Result.NONE, pw); }
            @Override public void onFailure(PasswordRepository.Failure f) { post(now().state, false, resultOf(f), null); }
        });
    }

    /** Hides a shown password. */
    public void hide() { post(now().state, now().busy, now().result, null); }

    static Result resultOf(PasswordRepository.Failure f) {
        switch (f) {
            case WEAK_PASSWORD: return Result.WEAK_PASSWORD;
            case MISMATCH: return Result.MISMATCH;
            case BUSY: return Result.BUSY;
            case UNREACHABLE: return Result.UNREACHABLE;
            case REJECTED: return Result.REJECTED;
            case NOT_GENERATED: return Result.NOT_GENERATED;
            default: return Result.FAILED;
        }
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final String service;

        public Factory(String service) { this.service = service; }

        @NonNull
        @Override
        @SuppressWarnings("unchecked")
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(ServicePasswordViewModel.class)) {
                return (T) new ServicePasswordViewModel(new PasswordRepositoryImpl(), service);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
