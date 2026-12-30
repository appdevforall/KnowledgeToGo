/*
 * ============================================================================
 * Name        : ContentShareFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-376. Shows the Share invite: two stacked QR sections (join the hotspot, then
 *               scan to receive) once the sender foreground service has opened the share session.
 *               The Hotspot / Wi-Fi strip is the one place that takes or gives back the share's hold
 *               on the hotspot (HotspotMode, K2GO-577). Done or Back closes the gate and the hold
 *               via the service.
 * ============================================================================
 */
package org.appdevforall.k2go.contentexchange.presentation;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.contentexchange.data.ShareHandshake;
import org.appdevforall.k2go.contentexchange.domain.ShareProgress;
import org.appdevforall.k2go.contentexchange.domain.ShareTransport;
import org.appdevforall.k2go.hotspot.HotspotMode;
import org.appdevforall.k2go.hotspot.HotspotPermissions;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.hotspot.data.ApAddressResolver;
import org.appdevforall.k2go.hotspot.data.HotspotPrereqReader;
import org.appdevforall.k2go.hotspot.presentation.HotspotBandSwitch;
import org.appdevforall.k2go.hotspot.presentation.HotspotPrereqChecklist;
import org.appdevforall.k2go.redesign.LibraryActivity;
import org.appdevforall.k2go.redesign.CodeText;
import org.appdevforall.k2go.redesign.QrSection;
import org.appdevforall.k2go.redesign.SegmentedTabs;
import org.appdevforall.k2go.sync.transport.NetworkStateLiveData;
import org.appdevforall.k2go.ui.dialog.BrandDialog;
import org.appdevforall.k2go.ui.notice.ActionNotice;
import org.appdevforall.k2go.ui.notice.BottomFadeScrollView;
import org.appdevforall.k2go.util.ByteFormatter;

public class ContentShareFragment extends Fragment {

    private TextView subtitle;
    private TextView status;
    private TextView waiting;
    private View joinRoot;
    private View receiveRoot;
    private QrSection secJoin;
    private QrSection secReceive;
    private View codeLabel;
    private View codeBlock;
    private TextView codeText;
    private BottomFadeScrollView scroll;
    private ActionNotice joinNotice;
    /** The invite shown as text; Copy / Share hand out this exact payload. */
    private String invitePayload = "";
    private View transportRow;
    private TextView transportHotspot;
    private TextView transportWifi;
    private Button done;
    private Button retry;
    private View progressBlock;
    private com.google.android.material.progressindicator.LinearProgressIndicator progressBar;
    private TextView progressDetail;

    private final ShareSession session = ContentShareService.session();
    private final LocalHotspotManager hs = LocalHotspotManager.get();
    // K2GO-641: the shared "Wi-Fi is off" prompt, shown once while the hotspot is parked on NEEDS_WIFI.
    private BrandDialog.Handle wifiPrompt;

    /** One-shot guard so a re-entrant render() does not schedule the back-pop twice (K2GO-427). */
    private boolean leaving;

    private ActivityResultLauncher<String[]> hotspotPerm;

    @Override
    public void onCreate(@Nullable Bundle s) {
        super.onCreate(s);
        // The answer re-applies the choice; it never asks again (HotspotMode keeps that latch).
        hotspotPerm = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), r -> {
            // An ended share released the hotspot; a late answer must not take it again.
            if (isAdded() && session.hasSession() && !session.isEnded()) {
                mode().resume();
                render();
            }
        });
    }

    /** This run's Hotspot / Wi-Fi choice; it lives in the session so it outlasts this view. */
    private HotspotMode mode() {
        return session.hotspotMode(requireContext());
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_content_share, container, false);
        subtitle = root.findViewById(R.id.k2go_cxs_subtitle);
        status = root.findViewById(R.id.k2go_cxs_status);
        waiting = root.findViewById(R.id.k2go_cxs_waiting);
        done = root.findViewById(R.id.k2go_cxs_done);
        retry = root.findViewById(R.id.k2go_cxs_retry);
        progressBlock = root.findViewById(R.id.k2go_cxs_progress);
        progressBar = root.findViewById(R.id.k2go_cxs_progress_bar);
        progressDetail = root.findViewById(R.id.k2go_cxs_progress_detail);

        joinRoot = root.findViewById(R.id.k2go_cxs_join);
        receiveRoot = root.findViewById(R.id.k2go_cxs_receive);
        secJoin = new QrSection(joinRoot, R.id.sec_qr_frame, R.id.sec_qr, R.id.sec_qr_ph,
                R.id.sec_caption, R.id.sec_subcaption, R.id.sec_fallback_toggle, R.id.sec_fallback, R.id.sec_fallback_values);
        secReceive = new QrSection(receiveRoot, R.id.sec_qr_frame, R.id.sec_qr, R.id.sec_qr_ph,
                R.id.sec_caption, R.id.sec_subcaption, R.id.sec_fallback_toggle, R.id.sec_fallback, R.id.sec_fallback_values);
        QrSection.setStep(joinRoot, "1", getString(R.string.k2go_cx_share_step_join));
        scroll = root.findViewById(R.id.k2go_cxs_scroll);
        joinNotice = new ActionNotice(scroll, joinRoot.findViewById(R.id.sec_notice), secJoin.frame,
                ActionNotice.QR_MARGIN_DP, null, () -> HotspotBandSwitch.to24Ghz(this));

        codeLabel = root.findViewById(R.id.k2go_code_label);
        codeBlock = root.findViewById(R.id.k2go_code_block);
        codeText = root.findViewById(R.id.k2go_code_text);
        root.findViewById(R.id.k2go_code_copy).setOnClickListener(v -> CodeText.copy(v, invitePayload));
        root.findViewById(R.id.k2go_code_share).setOnClickListener(v -> CodeText.share(requireContext(), invitePayload));

        transportRow = root.findViewById(R.id.k2go_cxs_transport);
        transportHotspot = root.findViewById(R.id.k2go_cxs_transport_hotspot);
        transportWifi = root.findViewById(R.id.k2go_cxs_transport_wifi);
        transportHotspot.setOnClickListener(v -> requestMode(HotspotMode.Mode.HOTSPOT));
        transportWifi.setOnClickListener(v -> requestMode(HotspotMode.Mode.WIFI));

        done.setOnClickListener(v -> stopAndLeave());
        retry.setOnClickListener(v -> setMode(HotspotMode.Mode.HOTSPOT));
        // Back ends the share like Done (a share left running would make the next Share reopen it
        // instead of the new selection), but asks first, as Clone does: Back is easy to hit mid-transfer.
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(),
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        if (session.hasError() || session.isEnded()) {
                            stopAndLeave();   // nothing is being sent
                            return;
                        }
                        new BrandDialog(requireContext())
                                .setTitle(R.string.k2go_clone_stopshare_title)
                                // Own message, not Clone's "can start again": resume is not
                                // guaranteed for every app yet (K2GO-577 covers ZIM only).
                                .setMessage(R.string.k2go_cx_share_stop_msg)
                                .setNegative(R.string.k2go_cancel, null)
                                .setDestructive(R.string.k2go_clone_stop_confirm, () -> stopAndLeave())
                                .show();
                    }
                });
        // The AP IPv4 lands a beat after the hotspot reports ON; re-render when it (or the phase) changes
        // so the receive QR appears the moment every piece is ready. Observed once, tied to the view.
        hs.state().observe(getViewLifecycleOwner(), st -> render());
        // K2GO-376: also re-render on any network change (Wi-Fi off/on gives a new DHCP IP), so the
        // Wi-Fi-transport QR never advertises a stale station address. Same reactive trigger Connect and
        // Clone use (ADFA-5064); renderInvite() re-resolves the station IP and redraws the QR.
        NetworkStateLiveData.get(requireContext()).observe(getViewLifecycleOwner(), t -> render());
        // K2GO-615: Location turned on from the quick settings does not resume this screen.
        new org.appdevforall.k2go.hotspot.LocationModeLiveData(requireContext()).observe(getViewLifecycleOwner(), t -> {
            if (session.hasSession() && !session.isEnded()) mode().allowNewStart();
            render();
        });
        // K2GO-641: a Wi-Fi Direct group is lost when the user turns Wi-Fi off; turning it back on does
        // not resume this screen, so mirror the Location recovery on the Wi-Fi state. Act only on the
        // on transition (the broadcast is sticky and also fires on off), so it never races onLost.
        new org.appdevforall.k2go.hotspot.WifiStateLiveData(requireContext()).observe(getViewLifecycleOwner(), t -> {
            if (!LocalHotspotManager.isWifiEnabled(requireContext())) return;
            if (session.hasSession() && !session.isEnded()) mode().allowNewStart();
            render();
        });
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        // The token/manifest arrive from the service worker; re-render when the session state changes.
        session.setListener(() -> {
            if (isAdded()) {
                render();
            }
        });
        mode().allowNewStart();   // K2GO-615: a failed hotspot may start again once on return
        render();
    }

    @Override
    public void onPause() {
        super.onPause();
        session.setListener(null);
    }

    @Override
    public void onDestroyView() {
        // Stop any "resolving..." ellipsis so its Handler cannot tick a destroyed view (K2GO-375).
        if (secJoin != null) {
            secJoin.stopPending();
        }
        if (secReceive != null) {
            secReceive.stopPending();
        }
        // K2GO-641: drop the Wi-Fi-off dialog so its window cannot leak past the view.
        if (wifiPrompt != null) { wifiPrompt.dismiss(); wifiPrompt = null; }
        leaving = false;
        super.onDestroyView();
    }

    /** K2GO-641: the checklist's red button and system Back exit to the Library tab (never trapped).
     *  It is a way out of the screen, so it ends the share like Done and Back (K2GO-545). */
    private void backToLibrary() {
        ContentShareService.dismiss(requireContext());
        LibraryActivity.openLibraryTab(requireContext());
    }

    private void render() {
        if (!isAdded() || secReceive == null) {
            return;
        }
        // A cleared / absent session means the share was stopped: leave this screen.
        if (!session.hasSession()) {
            goBack();
            return;
        }
        // K2GO-577: an ended share keeps its result on screen. The service already let go of the
        // hotspot, so this screen must not take it again.
        if (session.isEnded()) {
            showEnded(session.progress());
            return;
        }
        // Apply the choice on every render, not only on resume: the service opens the session after
        // this screen first resumes. Hotspot holds the hotspot and asks the permission at most once.
        if (mode().ensure()) {
            hotspotPerm.launch(HotspotPermissions.required());
        }
        // Same "N selected : size" line Content manager showed before Share.
        subtitle.setText(getString(R.string.k2go_cx_selected_fmt, session.itemCount(),
                ByteFormatter.humanBytes(session.totalBytes())));

        if (session.hasError()) {
            showStatus(session.errorMessage() != null
                    ? session.errorMessage() : getString(R.string.k2go_cx_share_error));
            speakStatus();
            return;
        }
        if (session.isPreparing()) {
            ProgressSpeaker.forget(progressBar, "share");   // a new share: its end is news
            showStatus(getString(R.string.k2go_cx_share_preparing));
            return;
        }
        // K2GO-577: once the receiver starts, its progress replaces the invite.
        ShareProgress progress = session.progress();
        if (progress != null && progress.hasActivity()) {
            showTransfer(progress);
            return;
        }
        // READY: the gate exists; the QR needs the hotspot up and its address resolved.
        ProgressSpeaker.forget(progressBar, "share");
        renderInvite();
    }

    /** The receiver is pulling: overall bar and bytes, no invite (K2GO-577). */
    private void showTransfer(ShareProgress p) {
        hideCards(false, false);
        status.setVisibility(View.GONE);
        progressBlock.setVisibility(View.VISIBLE);
        int percent = p.percent(session.totalBytes(), session.itemCount());
        progressBar.setProgressCompat(percent, true);
        ProgressSpeaker.report(progressBar, "share", getString(R.string.k2go_cx_share_title), null, percent, false);
        String overall = getString(R.string.k2go_cx_export_overall_fmt, percent);
        long moved = p.movedBytes();
        progressDetail.setText(moved > 0
                ? ByteFormatter.humanBytes(moved) + " / " + ByteFormatter.humanBytes(session.totalBytes())
                        + "  :  " + overall
                : overall);
        waiting.setVisibility(View.VISIBLE);
    }

    /** How the share ended, in place of the stale invite (K2GO-577). */
    private void showEnded(ShareProgress p) {
        showStatus(getString(ShareSession.endedMessage(p)));
        speakStatus();
    }

    /** An end is news also when no transfer ran. */
    private void speakStatus() {
        ProgressSpeaker.report(status, "share", getString(R.string.k2go_cx_share_title), status.getText(), -1, false);
    }

    private void renderInvite() {
        boolean hotspot = mode().isHotspot();
        LocalHotspotManager.State st = hs.state().getValue();
        LocalHotspotManager.Phase phase = st != null ? st.phase : LocalHotspotManager.Phase.OFF;
        String ip;
        if (hotspot) {
            if (!LocalHotspotManager.isSupported()) {
                showModeStatus(R.string.k2go_cx_share_hotspot_unsupported, R.string.k2go_connect_try_wifi);
                return;
            }
            // K2GO-641: Wi-Fi Direct cannot form a group with Wi-Fi off, so the manager parked on
            // NEEDS_WIFI instead of silently falling back to a random-credential hotspot. Offer the choice.
            if (phase == LocalHotspotManager.Phase.NEEDS_WIFI) {
                if (LocalHotspotManager.isWifiEnabled(requireContext())) {
                    // The user turned Wi-Fi on and came back: close the prompt and re-attempt. start()
                    // now takes the Wi-Fi Direct path; render() reruns as the state advances.
                    if (wifiPrompt != null) { wifiPrompt.dismiss(); wifiPrompt = null; }
                    mode().resume();
                    showModeStatus(R.string.k2go_cx_share_starting_hotspot, 0);
                    return;
                }
                showModeStatus(R.string.k2go_hotspot_wifi_off_title, R.string.k2go_hotspot_wifi_off_hint);
                if (wifiPrompt == null || !wifiPrompt.getDialog().isShowing()) {
                    wifiPrompt = HotspotPrereqChecklist.show(this, this::backToLibrary);
                }
                return;
            }
            if ((phase == LocalHotspotManager.Phase.FAILED
                    || (phase != LocalHotspotManager.Phase.ON && !HotspotPermissions.granted(requireContext())))
                    && !HotspotPrereqReader.missing(requireContext()).isEmpty()) {
                // K2GO-641: a system toggle off (Location on API 32 and below) is the usual cause and has
                // no runtime prompt; offer the actionable checklist instead of the dead-end hint.
                showHotspotFailed(0);
                if (wifiPrompt == null || !wifiPrompt.getDialog().isShowing()) {
                    wifiPrompt = HotspotPrereqChecklist.show(this, this::backToLibrary);
                }
                return;
            }
            if (phase == LocalHotspotManager.Phase.FAILED) {
                showHotspotFailed(R.string.k2go_connect_try_wifi);
                return;
            }
            if (phase != LocalHotspotManager.Phase.ON && !HotspotPermissions.granted(requireContext())) {
                // Denied: Retry, or a tap on Hotspot, asks once more (HotspotMode.choose).
                showHotspotFailed(R.string.k2go_connect_enable_location);
                return;
            }
            if (phase != LocalHotspotManager.Phase.ON) {
                // OFF / STARTING: hold both slots until the hotspot is up.
                showSections(true);
                String starting = getString(R.string.k2go_cx_share_starting_hotspot);
                for (QrSection sec : new QrSection[]{secJoin, secReceive}) {
                    sec.setQrPending(requireContext(), starting);
                    sec.caption.setText("");
                    sec.subCaption.setText("");
                    sec.setFallback(requireContext(), null);
                }
                waiting.setVisibility(View.GONE);
                showInviteText(null);
                return;
            }
            ip = st.hotspotIp;
        } else {
            // Wi-Fi: both phones on the same network, so there is nothing to join and no hotspot.
            ip = ApAddressResolver.resolveStationWifiIp(requireContext());
            if (ip == null) {
                showModeStatus(R.string.k2go_connect_no_wifi, 0);
                return;
            }
        }
        showSections(hotspot);
        if (hotspot) {
            secJoin.setWifiJoin(requireContext(), st.ssid, st.passphrase, R.string.k2go_cx_share_join_caption);
        }

        // Section 2: the share invite QR. Needs the AP IPv4, which resolves a beat after ON.
        secReceive.subCaption.setText("");
        // The core returns its own path (/v1/share/<id>/manifest); the receiver reaches it through
        // the off-box gate prefix, so the invite carries the prefixed path.
        String invite = ip != null
                ? ShareHandshake.encode(ip, ShareTransport.SHARE_PORT, session.token(),
                        ShareTransport.SHARE_PATH_PREFIX + session.manifestUrl())
                : null;
        if (invite == null) {
            // No dead QR at a guessed address; hold the slot until the real AP IP arrives (render reruns).
            secReceive.setQrPending(requireContext(), getString(R.string.k2go_cx_share_resolving_address));
            secReceive.caption.setText("");   // no "Ready! Scan" until there is a QR to scan
            secReceive.setFallback(requireContext(), null);
            waiting.setVisibility(View.GONE);
        } else {
            secReceive.setQr(requireContext(), invite, null);
            secReceive.setFallback(requireContext(), null);
            waiting.setVisibility(View.VISIBLE);
        }
        showInviteText(invite);
    }

    /** Show the invite as copyable text under the QR, or hide the block when there is no invite. */
    private void showInviteText(@Nullable String invite) {
        invitePayload = invite != null ? invite : "";
        codeText.setText(invitePayload);
        int vis = invite != null ? View.VISIBLE : View.GONE;
        codeLabel.setVisibility(vis);
        codeBlock.setVisibility(vis);
    }

    /**
     * A tab tap. Leaving Hotspot gives the hotspot back, which drops a receiver joined to it, so warn
     * first when someone may be connected. A tap on the current tab re-applies it (the retry path
     * after a denied permission).
     */
    private void requestMode(HotspotMode.Mode target) {
        if (!mode().switchDropsClients(target)) {
            setMode(target);
            return;
        }
        new BrandDialog(requireContext())
                .setTitle(getString(R.string.k2go_clone_switch_title, getString(R.string.k2go_cx_share_transport_wifi)))
                .setMessage(R.string.k2go_clone_switch_msg)
                .setNegative(R.string.k2go_cancel, null)
                .setPositive(R.string.k2go_clone_switch_confirm, () -> setMode(target))
                .show();
    }

    private void setMode(HotspotMode.Mode target) {
        if (!isAdded() || !session.hasSession()) {
            return;
        }
        if (mode().choose(target)) {
            hotspotPerm.launch(HotspotPermissions.required());
        }
        scroll.scrollTo(0, 0);   // before the render: a later scroll would undo the notice placement
        render();
    }

    /** Show a single status line (preparing / hotspot / error) instead of the two QR cards. */
    private void showStatus(String text) {
        showStatus(text, false, false);
    }

    private void showStatus(String text, boolean strip, boolean canRetry) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
        hideCards(strip, canRetry);
    }

    /**
     * Hide the invite cards, the progress and the invite text; the strip and Retry only when not asked
     * for. Each view is set one time: each poll draws this screen again, and a hide followed by a show
     * takes the focus of TalkBack or a keyboard away.
     */
    private void hideCards(boolean strip, boolean canRetry) {
        secJoin.stopPending();
        secReceive.stopPending();
        joinRoot.setVisibility(View.GONE);
        receiveRoot.setVisibility(View.GONE);
        transportRow.setVisibility(strip ? View.VISIBLE : View.GONE);
        progressBlock.setVisibility(View.GONE);
        waiting.setVisibility(View.GONE);
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
        showInviteText(null);
    }

    /** A status under the strip: the chosen transport cannot carry the share yet. [hint] 0 = none. */
    private void showModeStatus(int message, int hint) {
        showModeStatus(message, hint, false);
    }

    private void showModeStatus(int message, int hint, boolean canRetry) {
        showStatus(hint != 0 ? getString(message) + "\n" + getString(hint) : getString(message), true, canRetry);
        paintTabs();
    }

    /** The hotspot did not start: say so and offer Retry (K2GO-545). */
    private void showHotspotFailed(int hint) {
        showModeStatus(R.string.k2go_cx_share_hotspot_failed, hint, true);
    }

    private void paintTabs() {
        transportRow.setVisibility(View.VISIBLE);
        boolean hotspot = mode().isHotspot();
        SegmentedTabs.paint(transportHotspot, hotspot);
        SegmentedTabs.paint(transportWifi, !hotspot);
    }

    /** The QR cards; the join card only on Hotspot (on Wi-Fi there is nothing to join). */
    private void showSections(boolean join) {
        status.setVisibility(View.GONE);
        progressBlock.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        joinRoot.setVisibility(join ? View.VISIBLE : View.GONE);
        receiveRoot.setVisibility(View.VISIBLE);
        LocalHotspotManager.State st = hs.state().getValue();
        joinNotice.show(join && st != null && st.hiddenFromOnly24()
                ? getString(R.string.k2go_notice_only_24) : null, null);
        paintTabs();
        numberSteps();
    }

    /** Number the steps the user sees: with the join step hidden (Wi-Fi transport), the invite is 1.
     *  The caption is Clone's one-code / two-code wording. */
    private void numberSteps() {
        boolean joinShown = joinRoot.getVisibility() == View.VISIBLE;
        QrSection.setStep(receiveRoot, joinShown ? "2" : "1", getString(R.string.k2go_cx_action_share));
        secReceive.caption.setText(joinShown ? R.string.k2go_clone_ready_scan2 : R.string.k2go_clone_ready_scan);
    }

    private void stopAndLeave() {
        ContentShareService.dismiss(requireContext());
        goBack();
    }

    /**
     * Leave this screen. Mirrors ExportProgressFragment: the pop is deferred to the next main-loop tick
     * and re-checked there, so a render() driven from inside a FragmentManager transaction (the listener,
     * or the service beginning the session on a later message) never calls popBackStack mid-transaction
     * ("FragmentManager is already executing transactions", K2GO-427).
     */
    private void goBack() {
        if (leaving) {
            return;
        }
        View v = getView();
        if (v == null) {
            return;
        }
        leaving = true;
        v.post(() -> {
            if (!isAdded()) {
                return;
            }
            if (session.hasSession()) {
                leaving = false;   // a run exists now: stay, and let a later leave (Done) reschedule
                return;
            }
            getParentFragmentManager().popBackStack();
        });
    }
}
