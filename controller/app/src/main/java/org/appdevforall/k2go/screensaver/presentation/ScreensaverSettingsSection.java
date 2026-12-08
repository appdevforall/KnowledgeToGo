/*
 * ============================================================================
 * Name        : ScreensaverSettingsSection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. The Settings > Theme section: a switch to turn the screensaver on or off
 *               and, when it is on, a slider for the idle time (15 to 60 minutes in steps of 15).
 *               It observes ScreensaverSettingsViewModel and keeps no state of its own.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.LabelFormatter;
import com.google.android.material.slider.Slider;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.redesign.SettingsUi;
import org.appdevforall.k2go.screensaver.domain.IdlePolicy;
import org.appdevforall.k2go.ui.K2GoText;

public final class ScreensaverSettingsSection {

    private ScreensaverSettingsSection() {}

    /** Adds the section to {@code list} and binds it to the fragment's view lifecycle. */
    public static void attach(Fragment fragment, LinearLayout list) {
        Context ctx = fragment.requireContext();
        ScreensaverSettingsViewModel vm = new ViewModelProvider(fragment,
                new ScreensaverSettingsViewModelFactory(ctx)).get(ScreensaverSettingsViewModel.class);

        SettingsUi.sectionHeader(ctx, list, ctx.getString(R.string.k2go_screensaver_title));

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.k2go_card_bg);
        int pad = dp(ctx, 16);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(ctx, 8);
        list.addView(card, clp);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);
        // The section label already names the screensaver: the card starts with what it does.
        LinearLayout about = new LinearLayout(ctx);
        about.setOrientation(LinearLayout.VERTICAL);
        top.addView(about, new LinearLayout.LayoutParams(0, -2, 1f));
        about.addView(K2GoText.body(ctx, ctx.getString(R.string.k2go_screensaver_sub), R.color.k2go_ink));
        TextView second = K2GoText.body(ctx, ctx.getString(R.string.k2go_screensaver_sub2), R.color.k2go_muted);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(ctx, 8);
        about.addView(second, sp);
        MaterialSwitch onOff = new MaterialSwitch(ctx);
        onOff.setMinimumHeight(0);
        onOff.setContentDescription(ctx.getString(R.string.k2go_screensaver_title));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.setMarginStart(dp(ctx, 8));
        top.addView(onOff, slp);

        LinearLayout delayBox = new LinearLayout(ctx);
        delayBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = dp(ctx, 16);
        card.addView(delayBox, dlp);
        TextView delay = K2GoText.body(ctx, "", R.color.k2go_ink);
        delayBox.addView(delay);
        Slider slider = new Slider(ctx);
        slider.setValueFrom(IdlePolicy.MIN_CHOICE_MIN);
        slider.setValueTo(IdlePolicy.MAX_CHOICE_MIN);
        slider.setStepSize(IdlePolicy.STEP_MIN);
        // A Slider starts at 0, out of this range: give it a valid value before the first draw.
        slider.setValue(IdlePolicy.MIN_CHOICE_MIN);
        slider.setLabelBehavior(LabelFormatter.LABEL_GONE);
        slider.setContentDescription(ctx.getString(R.string.k2go_screensaver_delay_desc));
        delayBox.addView(slider, new LinearLayout.LayoutParams(-1, -2));

        vm.state().observe(fragment.getViewLifecycleOwner(), st -> {
            if (st == null) return;
            if (onOff.isChecked() != st.enabled) onOff.setChecked(st.enabled);
            delayBox.setVisibility(st.enabled ? View.VISIBLE : View.GONE);
            if (slider.getValue() != st.minutes) slider.setValue(st.minutes);
            delay.setText(ctx.getString(R.string.k2go_screensaver_delay, st.minutes));
        });
        onOff.setOnCheckedChangeListener((b, checked) -> vm.setEnabled(checked));
        slider.addOnChangeListener((s, value, fromUser) -> {
            if (fromUser) vm.setMinutes(Math.round(value));
        });
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
