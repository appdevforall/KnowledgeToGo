/*
 * ============================================================================
 * Name        : HotspotBandSwitch.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-686. The "Switch to 2.4 GHz" button of the share screens.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.presentation;

import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.ui.dialog.BrandDialog;

/** Asks when a device is, or may be, joined (it loses the connection), then switches the hotspot. */
public final class HotspotBandSwitch {

    private HotspotBandSwitch() {}

    public static void to24Ghz(Fragment host) {
        LocalHotspotManager hs = LocalHotspotManager.get();
        LocalHotspotManager.State st = hs.state().getValue();
        if (st == null || !st.mayHaveClients()) { hs.switchTo24Ghz(host.requireContext()); return; }
        new BrandDialog(host.requireContext())
                .setTitle(host.getString(R.string.k2go_clone_switch_title, host.getString(R.string.k2go_hotspot_band_24)))
                .setMessage(R.string.k2go_connect_switch_msg)
                .setNegative(R.string.k2go_cancel, null)
                .setPositive(R.string.k2go_clone_switch_confirm,
                        () -> { if (host.isAdded()) hs.switchTo24Ghz(host.requireContext()); })
                .show();
    }
}
