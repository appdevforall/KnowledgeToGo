/*
 * ============================================================================
 * Name        : LicensesFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Settings -> About -> Open-source licenses: every component in a
 *               section, with its version and licenses. A tap opens LicenseDetailFragment.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.progressindicator.CircularProgressIndicator;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.licenses.domain.Group;
import org.appdevforall.k2go.licenses.domain.LicenseEntry;
import org.appdevforall.k2go.licenses.domain.LicenseSection;
import org.appdevforall.k2go.redesign.LibraryActivity;
import org.appdevforall.k2go.redesign.SettingsUi;
import org.appdevforall.k2go.ui.K2GoHeaderView;

public class LicensesFragment extends Fragment {

    private LinearLayout list;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_settings_sub, c, false);
        ((K2GoHeaderView) root.findViewById(R.id.k2go_sub_header)).setTitle(getString(R.string.k2go_settings_licenses));
        list = root.findViewById(R.id.k2go_sub_list);
        LicensesViewModel vm = viewModel(this);
        vm.state().observe(getViewLifecycleOwner(), this::render);
        vm.load();
        return root;
    }

    /** Activity scope: the list and the detail read the same loaded data. */
    static LicensesViewModel viewModel(Fragment f) {
        return new ViewModelProvider(f.requireActivity(), new LicensesViewModelFactory(f.requireContext()))
                .get(LicensesViewModel.class);
    }

    private void render(LicensesUiState st) {
        if (list == null || st == null) return;
        Context ctx = requireContext();
        list.removeAllViews();
        SettingsUi.caption(ctx, list, getString(R.string.k2go_licenses_intro));
        switch (st.status) {
            case LOADING:
                list.addView(spinner(ctx));
                return;
            case FAILED:
                SettingsUi.caption(ctx, list, getString(R.string.k2go_licenses_failed));
                return;
            case READY:
            default:
                for (LicenseSection section : st.sections) {
                    SettingsUi.sectionHeader(ctx, list, getString(sectionTitle(section.group())));
                    for (LicenseEntry e : section.entries()) {
                        // No license id (public domain, or one license per part): the detail explains it.
                        String licenses = TextUtils.join(", ", e.licenseIds());
                        String id = e.component().id();
                        SettingsUi.row(ctx, list, e.component().name(), licenses, e.component().version(),
                                v -> openDetail(id));
                    }
                }
        }
    }

    private void openDetail(String componentId) {
        if (getActivity() instanceof LibraryActivity) {
            ((LibraryActivity) getActivity()).openSettingsSub(LicenseDetailFragment.newInstance(componentId));
        }
    }

    @StringRes
    static int sectionTitle(Group g) {
        switch (g) {
            case SELF:    return R.string.k2go_licenses_sec_self;
            case NATIVE:  return R.string.k2go_licenses_sec_native;
            case LIBRARY: return R.string.k2go_licenses_sec_library;
            case DATA:    return R.string.k2go_licenses_sec_data;
            case ASSETS:  return R.string.k2go_licenses_sec_assets;
            case APP:
            default:      return R.string.k2go_licenses_sec_app;
        }
    }

    static View spinner(Context ctx) {
        CircularProgressIndicator p = new CircularProgressIndicator(ctx);
        p.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Math.round(24 * ctx.getResources().getDisplayMetrics().density);
        lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        p.setLayoutParams(lp);
        return p;
    }
}
