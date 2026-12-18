/*
 * ============================================================================
 * Name        : GetMirrorEditionsUseCase.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The editions that a local rootfs mirror can serve. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.rootfs.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * An edition is available when the mirror answers its pointer with a plausible size (the same
 * rule as {@link GetRootfsSizeUseCase}). The fact lives on the mirror: this keeps no copy. The
 * signature check before the download stays the security gate; this only stops a selection that
 * cannot work.
 */
public final class GetMirrorEditionsUseCase {

    private final RootfsRepository repository;

    public GetMirrorEditionsUseCase(RootfsRepository repository) {
        this.repository = repository;
    }

    /** Must run off the main thread: one network read per tier. */
    public Set<RootfsTier> execute(RootfsAbi abi) {
        Set<RootfsTier> available = EnumSet.noneOf(RootfsTier.class);
        for (RootfsTier tier : RootfsTier.values()) {
            Rootfs live = repository.fetchLive(tier, abi);
            if (live != null && live.isLive() && GetRootfsSizeUseCase.isPlausible(live.sizeBytes())) {
                available.add(tier);
            }
        }
        return available;
    }
}
