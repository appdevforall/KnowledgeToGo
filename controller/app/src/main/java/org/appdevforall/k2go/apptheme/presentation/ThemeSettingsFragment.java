/*
 * ============================================================================
 * Name        : ThemeSettingsFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Settings > Theme: the colour theme (light, follow system, dark) and the screensaver
 *               section. Reuses the settings sub-screen chrome (header + back + scroll list).
 * ============================================================================
 */
package org.appdevforall.k2go.apptheme.presentation;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.radiobutton.MaterialRadioButton;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.apptheme.domain.ThemeMode;
import org.appdevforall.k2go.redesign.SettingsUi;
import org.appdevforall.k2go.screensaver.presentation.ScreensaverSettingsSection;
import org.appdevforall.k2go.ui.K2GoHeaderView;
import org.appdevforall.k2go.ui.K2GoText;

public class ThemeSettingsFragment extends Fragment {

    /** Labels in the order of {@link ThemeMode}: light, follow system, dark. */
    private static final int[] LABELS = {R.string.k2go_theme_light, R.string.k2go_theme_system, R.string.k2go_theme_dark};

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_settings_sub, c, false);
        ((K2GoHeaderView) root.findViewById(R.id.k2go_sub_header)).setTitle(getString(R.string.k2go_settings_theme));
        LinearLayout list = root.findViewById(R.id.k2go_sub_list);
        Context ctx = requireContext();

        SettingsUi.sectionHeader(ctx, list, getString(R.string.k2go_theme_sec_colors));
        ThemeSettingsViewModel vm = new ViewModelProvider(this, new ThemeSettingsViewModelFactory(ctx))
                .get(ThemeSettingsViewModel.class);
        list.addView(themeChoices(ctx, vm), new LinearLayout.LayoutParams(-1, -2));
        ScreensaverSettingsSection.attach(this, list);
        return root;
    }

    private RadioGroup themeChoices(Context ctx, ThemeSettingsViewModel vm) {
        RadioGroup group = new RadioGroup(ctx);
        group.setOrientation(RadioGroup.VERTICAL);
        ThemeMode[] modes = ThemeMode.values();
        int[] ids = new int[modes.length];
        int pad = Math.round(16 * ctx.getResources().getDisplayMetrics().density);
        for (int i = 0; i < modes.length; i++) {
            ThemeMode mode = modes[i];
            MaterialRadioButton rb = new MaterialRadioButton(ctx);
            rb.setId(View.generateViewId());
            ids[i] = rb.getId();
            // The ViewModel gives the checked choice. A generated id can repeat after a process
            // restore, so a saved checked state could land on the wrong choice and apply it.
            rb.setSaveEnabled(false);
            rb.setText(getString(LABELS[i]));
            K2GoText.apply(rb, R.style.TextAppearance_K2Go_Body, R.color.k2go_ink, false);
            rb.setBackgroundResource(R.drawable.k2go_card_bg);
            rb.setPadding(pad / 2, pad, pad, pad);
            RadioGroup.LayoutParams lp = new RadioGroup.LayoutParams(-1, -2);
            lp.topMargin = pad / 2;
            group.addView(rb, lp);
            // Applying a theme can recreate the activity; this screen comes back on the back stack.
            rb.setOnCheckedChangeListener((b, checked) -> {
                if (checked) vm.choose(mode);
            });
        }
        vm.mode().observe(getViewLifecycleOwner(), current -> {
            if (current != null && group.getCheckedRadioButtonId() != ids[current.ordinal()]) {
                group.check(ids[current.ordinal()]);
            }
        });
        return group;
    }
}
