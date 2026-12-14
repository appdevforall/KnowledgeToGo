/*
 * ============================================================================
 * Name        : ModuleInstallState.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The module-install flow's scheduled list and queue verdict, discarded
 *               together (ADFA-5074).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;
import android.util.Log;

import org.appdevforall.k2go.install.presentation.ModuleQueueRepository;

/**
 * Everything the module-install flow remembers between screens, in one place to forget.
 *
 * <p><b>Why this exists.</b> {@link ModuleWishlist} is only cleared when the batch is handed
 * to the engine, not when the <em>system</em> goes away, so it outlived a wipe: a stale
 * wishlist is a scheduled install that survived the box it was scheduled against. At best it
 * repeats work the new tier already shipped; at worst it runs a runrole nobody asked for in
 * this run.
 *
 * <p>The ordered list of a running batch is not stored here or anywhere on disk: the queue
 * state carries it ({@code ModuleQueueState.batch}) and it ends with the run. A stored copy
 * outlived its run and made the install index wait for a queue that was not running.
 *
 * <p>The content side already had this — four wishlists behind {@code PendingContent} — and
 * the module wishlist was not in that enumeration, because a module install is not content.
 * Rather than teach more call sites to list it, it is cleared here, and both facades sit
 * behind {@code PendingWork} so no caller enumerates anything.
 *
 * <p><b>Not {@code HiddenModules}</b>, which also persists module keys. That one records which
 * modules the user chose not to see on Home — a preference about the app, not work arranged
 * against a system — so it is meant to outlive a wipe. Named here because it looks like a
 * third store to anyone grepping for module keys, and the next person should not have to work
 * out why it was left alone.
 */
public final class ModuleInstallState {

    private static final String TAG = "K2Go-ModuleState";

    private ModuleInstallState() {
    }

    /**
     * Forgets both: what was scheduled, and what a previous run was installing.
     *
     * <p>Called where the content wishlists are dropped — a fresh wizard run, and a completed
     * system replacement — because it is the same event for the same reason: the work was
     * arranged against a system that no longer exists.
     */
    public static void clearAll(Context ctx) {
        if (ctx == null) {
            return;
        }
        Context app = ctx.getApplicationContext();
        // Unconditional: asking first cost a SharedPreferences read purely to decide whether
        // to log, and one caller is the wizard's onCreate: main-thread disk for a message.
        // The clear is idempotent, so there is nothing to guard.
        ModuleWishlist.clear(app);

        // ADFA-5074: and the queue's own verdict, which is held in memory for the life of the
        // process. A finished install leaves it on DONE, and the install index reads that phase
        // to decide whether a row is complete — so a new run drew a green check over a maps
        // install that had not started, and only corrected itself when the real runrole
        // published RUNNING. The row was trusting a verdict without asking whose it was.
        //
        // Never over a live one: a runrole in flight owns this state, and posting idle under it
        // would replace a true report with a false one. On a replacement the queue has already
        // been stopped; on a fresh wizard run there is nothing to stop.
        ModuleQueueRepository queue = ModuleQueueRepository.get();
        if (!queue.isRunning()) {
            queue.postIdle();
        }
        Log.i(TAG, "module install state discarded (scheduled list, queue verdict)");
    }
}
