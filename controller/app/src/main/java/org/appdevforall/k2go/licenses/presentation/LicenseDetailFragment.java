/*
 * ============================================================================
 * Name        : LicenseDetailFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. One component: version, copyright notes, links to its source and
 *               website, and the full text of each of its licenses.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.licenses.domain.Component;
import org.appdevforall.k2go.licenses.domain.License;
import org.appdevforall.k2go.licenses.domain.LicenseEntry;
import org.appdevforall.k2go.redesign.SettingsUi;
import org.appdevforall.k2go.ui.K2GoHeaderView;
import org.appdevforall.k2go.ui.K2GoText;

public class LicenseDetailFragment extends Fragment {

    private static final String ARG_ID = "component_id";

    private K2GoHeaderView header;
    private LinearLayout list;

    public static LicenseDetailFragment newInstance(String componentId) {
        LicenseDetailFragment f = new LicenseDetailFragment();
        Bundle b = new Bundle();
        b.putString(ARG_ID, componentId);
        f.setArguments(b);
        return f;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_settings_sub, c, false);
        header = root.findViewById(R.id.k2go_sub_header);
        header.setTitle(getString(R.string.k2go_settings_licenses));
        list = root.findViewById(R.id.k2go_sub_list);
        LicensesViewModel vm = LicensesFragment.viewModel(this);
        vm.state().observe(getViewLifecycleOwner(), this::render);
        vm.load();
        return root;
    }

    private void render(LicensesUiState st) {
        if (list == null || st == null) return;
        Context ctx = requireContext();
        list.removeAllViews();
        if (st.status == LicensesUiState.Status.LOADING) {
            list.addView(LicensesFragment.spinner(ctx));
            return;
        }
        LicenseEntry e = st.find(requireArguments().getString(ARG_ID, ""));
        if (e == null) {
            SettingsUi.caption(ctx, list, getString(R.string.k2go_licenses_failed));
            return;
        }
        Component c = e.component();
        header.setTitle(c.name());
        if (!c.version().isEmpty()) {
            SettingsUi.caption(ctx, list, getString(R.string.k2go_licenses_version, c.version()));
        }
        if (!c.description().isEmpty()) {
            list.addView(text(ctx, c.description(), false), margins(ctx, 8));
        }
        if (!c.sourceUrl().isEmpty()) {
            SettingsUi.row(ctx, list, getString(R.string.k2go_licenses_source), c.sourceUrl(), null,
                    v -> open(c.sourceUrl()));
        }
        if (!c.website().isEmpty() && !c.website().equals(c.sourceUrl())) {
            SettingsUi.row(ctx, list, getString(R.string.k2go_licenses_website), c.website(), null,
                    v -> open(c.website()));
        }
        for (License l : e.licenses()) {
            SettingsUi.sectionHeader(ctx, list, l.name());
            if (!l.text().isEmpty()) {
                list.addView(text(ctx, l.text(), true), margins(ctx, 4));
            } else {
                SettingsUi.row(ctx, list, getString(R.string.k2go_licenses_text_online), l.url(), null,
                        v -> open(l.url()));
            }
        }
    }

    /** License text and notes: Label scale in ink, selectable so the user can copy it. */
    private static TextView text(Context ctx, String s, boolean selectable) {
        TextView t = K2GoText.label(ctx, s, R.color.k2go_ink);
        t.setTextIsSelectable(selectable);
        return t;
    }

    private static LinearLayout.LayoutParams margins(Context ctx, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Math.round(topDp * ctx.getResources().getDisplayMetrics().density);
        return lp;
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException ignored) {
            // No browser on the phone: the link stays visible in the row.
        }
    }
}
