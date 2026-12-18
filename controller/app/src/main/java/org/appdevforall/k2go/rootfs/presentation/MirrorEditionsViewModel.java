/*
 * ============================================================================
 * Name        : MirrorEditionsViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The editions that the local rootfs mirror can serve, for the
 *               setup edition picker.
 * ============================================================================
 */
package org.appdevforall.k2go.rootfs.presentation;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.rootfs.data.LocalRootfsMirror;
import org.appdevforall.k2go.rootfs.data.RootfsCatalog;
import org.appdevforall.k2go.rootfs.data.RootfsRemoteDataSource;
import org.appdevforall.k2go.rootfs.data.RootfsRepositoryImpl;
import org.appdevforall.k2go.rootfs.domain.GetMirrorEditionsUseCase;
import org.appdevforall.k2go.rootfs.domain.RootfsAbi;
import org.appdevforall.k2go.rootfs.domain.RootfsTier;

import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@link #mirrorMode()}: a debug build with the local mirror marker. Then {@link #available()} is
 * null until the mirror answered, and then the set of editions it serves.
 *
 * <p>The read goes to the developer's own LAN host that the marker names, in a debug build, so it
 * does not ask NetworkCostAdmission (that policy is about internet traffic of a user).
 */
public class MirrorEditionsViewModel extends ViewModel {

    private static final String TAG = "MirrorEditions";

    private final GetMirrorEditionsUseCase useCase;
    private final RootfsAbi abi;
    private final boolean mirrorMode;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final MutableLiveData<Set<RootfsTier>> available = new MutableLiveData<>();
    private boolean started;

    public MirrorEditionsViewModel(GetMirrorEditionsUseCase useCase, RootfsAbi abi, boolean mirrorMode) {
        this.useCase = useCase;
        this.abi = abi;
        this.mirrorMode = mirrorMode;
    }

    public boolean mirrorMode() {
        return mirrorMode;
    }

    public LiveData<Set<RootfsTier>> available() {
        return available;
    }

    /** One read per ViewModel: a rotation does not ask the mirror again. No read without a mirror. */
    public void load() {
        if (started || !mirrorMode) {
            return;
        }
        started = true;
        executor.execute(() -> {
            Set<RootfsTier> found = useCase.execute(abi);
            if (found.isEmpty()) {
                // Step 1 then has nothing to select: say why, for the developer who set the marker.
                Log.w(TAG, "The local rootfs mirror serves no edition for " + abi.id()
                        + ": check the server and filesDir/enable-local-rootfs");
            }
            available.postValue(found);
        });
    }

    @Override
    protected void onCleared() {
        executor.shutdownNow();
    }

    /** Wired by hand (no DI): the catalog needs a Context to read the mirror marker. */
    public static class Factory implements ViewModelProvider.Factory {
        private final Context appContext;

        public Factory(Context context) {
            this.appContext = context.getApplicationContext();
        }

        @NonNull
        @Override
        @SuppressWarnings("unchecked")
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(MirrorEditionsViewModel.class)) {
                RootfsCatalog catalog = new RootfsCatalog(appContext);
                GetMirrorEditionsUseCase useCase = new GetMirrorEditionsUseCase(
                        new RootfsRepositoryImpl(new RootfsRemoteDataSource(), catalog));
                return (T) new MirrorEditionsViewModel(useCase, catalog.detectAbi(),
                        LocalRootfsMirror.base(appContext) != null);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
