/*
 * ============================================================================
 * Name        : BatchOrder.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The rules that read the ordered module list of one install run. The queue runs
 *               the list in order, so a module before the current one is finished. Pure JVM, no
 *               Android. The list comes from ModuleQueueState.batch, which only the queue owner
 *               (InstallService) sets, and which lives only as long as the run.
 * ============================================================================
 */
package org.appdevforall.k2go.install.domain;

import java.util.List;

public final class BatchOrder {

    /** The maps role runs in the same queue, but the install index shows it as its own stage. */
    public static final String MAPS = "maps";

    private BatchOrder() {
    }

    /**
     * True when the queue moved past {@code key}: the key comes before {@code current} in
     * {@code batch}. False when either key is not in the batch.
     */
    public static boolean passed(List<String> batch, String key, String current) {
        if (batch == null || key == null || current == null) {
            return false;
        }
        int me = batch.indexOf(key);
        int cur = batch.indexOf(current);
        return me >= 0 && cur >= 0 && me < cur;
    }

    /** True when the batch holds at least one module that is not maps. */
    public static boolean hasModule(List<String> batch) {
        if (batch == null) {
            return false;
        }
        for (String k : batch) {
            if (k != null && !k.isEmpty() && !MAPS.equals(k)) {
                return true;
            }
        }
        return false;
    }
}
