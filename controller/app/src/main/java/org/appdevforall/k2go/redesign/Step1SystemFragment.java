package org.appdevforall.k2go.redesign;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.appdevforall.k2go.InstallationPlanner;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.applang.data.ContentLanguage;

/** Step 1 of "Set up your library": choose the system edition (apps) with a live storage bar.
 *  Edition sizes are resolved from the rootfs .meta4 (live when online); when offline they show
 *  the last-known value from RootfsCatalog — never hardcoded in the UI. */
public class Step1SystemFragment extends Fragment {

    private static final class Edition {
        final InstallationPlanner.Tier tier; final String name;
        final String desc;
        ImageView radio; TextView sizeView; View row;
        Edition(InstallationPlanner.Tier t, String n, String d) {
            tier = t; name = n; desc = d;
        }
    }

    /** Material 3 disabled emphasis for a row that cannot be selected. */
    private static final float DISABLED_ALPHA = 0.38f;

    private final List<Edition> editions = new ArrayList<>();
    private InstallationPlanner.Tier selected = InstallationPlanner.Tier.STANDARD;
    private View barUsed, barSystem, barFree, next;
    private LinearLayout bar;
    private TextView legend;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_setup_step1, container, false);
        WizardHelpButton.keepClear(root.findViewById(R.id.k2go_step1_title));   // K2GO-697
        // ADFA-4815: numbered step spine (same style as Clone/Connect) — step 1 active.
        StepSpine.render(root.findViewById(R.id.k2go_step_spine),
                new StepSpine.Step("1", getString(R.string.k2go_lbl_system), true, false),
                new StepSpine.Step("2", getString(R.string.k2go_lbl_content), false, false));
        bar = root.findViewById(R.id.k2go_storage_bar);
        barUsed = root.findViewById(R.id.k2go_bar_used);
        barSystem = root.findViewById(R.id.k2go_bar_system);
        barFree = root.findViewById(R.id.k2go_bar_free);
        legend = root.findViewById(R.id.k2go_storage_legend);
        tint(barUsed, R.color.k2go_muted);
        tint(barSystem, R.color.k2go_teal);
        tint(barFree, R.color.k2go_hairline);

        editions.clear();
        // ADFA-5295: no "Recommended" edition -- Standard's size edge no longer buys a real UX
        // advantage, so we don't steer users. K2GO-385: the dead badge scaffolding was removed.
        editions.add(new Edition(InstallationPlanner.Tier.BASIC, getString(R.string.k2go_edition_basic),
                getString(R.string.k2go_edition_basic_desc)));
        editions.add(new Edition(InstallationPlanner.Tier.STANDARD, getString(R.string.k2go_edition_standard),
                getString(R.string.k2go_edition_standard_desc)));
        editions.add(new Edition(InstallationPlanner.Tier.FULL, getString(R.string.k2go_edition_full),
                getString(R.string.k2go_edition_full_desc)));

        LinearLayout host = root.findViewById(R.id.k2go_editions);
        for (Edition e : editions) {
            View row = inflater.inflate(R.layout.view_k2go_edition, host, false);
            ((TextView) row.findViewById(R.id.k2go_edition_name)).setText(e.name);
            ((TextView) row.findViewById(R.id.k2go_edition_desc)).setText(e.desc);
            e.sizeView = row.findViewById(R.id.k2go_edition_size);
            e.sizeView.setText(sizeText(InstallationPlanner.fallbackOsSizeGb(e.tier))); // instant last-known
            e.radio = row.findViewById(R.id.k2go_edition_radio);
            e.row = row;
            row.setOnClickListener(v -> select(e.tier));
            host.addView(row);
            resolveEditionSize(e); // refine to the live .meta4 size when online
        }

        next = root.findViewById(R.id.k2go_step1_next);
        // With a local rootfs mirror: an edition the mirror does not serve cannot be
        // selected. Nothing is selectable until the mirror answered.
        org.appdevforall.k2go.rootfs.presentation.MirrorEditionsViewModel mirror =
                new androidx.lifecycle.ViewModelProvider(this,
                        new org.appdevforall.k2go.rootfs.presentation.MirrorEditionsViewModel.Factory(requireContext()))
                        .get(org.appdevforall.k2go.rootfs.presentation.MirrorEditionsViewModel.class);
        if (mirror.mirrorMode()) {
            applyMirrorEditions(null);
            mirror.available().observe(getViewLifecycleOwner(), this::applyMirrorEditions);
            mirror.load();
        }

        next.setOnClickListener(v -> {
            if (getActivity() instanceof SetupLibraryActivity) {
                ((SetupLibraryActivity) getActivity()).setSelectedTier(selected);
                ((SetupLibraryActivity) getActivity()).goToWizardContent();
            }
        });

        root.findViewById(R.id.k2go_step1_back).setOnClickListener(v -> {
            // ADFA-4982: setup is NOT complete until the install actually starts, so routing to
            // LibraryActivity here (which sees !complete) sends the user back to the wizard's setup
            // choice — resuming where they were, instead of a bare finish() to the Android home screen.
            android.content.Intent i = new android.content.Intent(requireContext(), LibraryActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            requireActivity().finish();
        });
        select(selected);
        return root;
    }

    private static String sizeText(double gb) { return String.format(Locale.US, "~ %.1f GB", gb); }

    private void resolveEditionSize(Edition e) {
        InstallationPlanner.calculateProjectedSize(requireContext(), e.tier, false,
                ContentLanguage.systemDefault(), null,
                new InstallationPlanner.PlanResultListener() {
                    @Override
                    public void onCalculated(InstallationPlanner.StorageProjection p) {
                        if (isAdded() && e.sizeView != null) e.sizeView.setText(sizeText(p.osSize));
                    }
                    @Override public void onError(String error) { /* keep last-known */ }
                });
    }

    private void select(InstallationPlanner.Tier tier) {
        selected = tier;
        if (getActivity() instanceof SetupLibraryActivity) {
            ((SetupLibraryActivity) getActivity()).setSelectedTier(tier);
        }
        for (Edition e : editions) {
            if (e.radio != null) {
                e.radio.setImageResource(e.tier == tier ? R.drawable.ic_radio_on : R.drawable.ic_radio_off);
            }
        }
        recomputeBar(tier);
    }

    /** {@code available} null = the mirror has not answered yet: nothing can be selected. */
    private void applyMirrorEditions(@Nullable java.util.Set<org.appdevforall.k2go.rootfs.domain.RootfsTier> available) {
        Edition firstOk = null;
        boolean selectedOk = false;
        for (Edition e : editions) {
            boolean ok = available != null
                    && available.contains(org.appdevforall.k2go.rootfs.domain.RootfsTier.valueOf(e.tier.name()));
            e.row.setEnabled(ok);
            e.row.setAlpha(ok ? 1f : DISABLED_ALPHA);
            if (ok && firstOk == null) firstOk = e;
            if (ok && e.tier == selected) selectedOk = true;
        }
        next.setEnabled(firstOk != null);
        next.setAlpha(firstOk != null ? 1f : DISABLED_ALPHA);   // the button tint has no disabled state
        if (!selectedOk && firstOk != null) select(firstOk.tier);
    }

    private void recomputeBar(InstallationPlanner.Tier tier) {
        InstallationPlanner.calculateProjectedSize(requireContext(), tier, false,
                ContentLanguage.systemDefault(), null,
                new InstallationPlanner.PlanResultListener() {
                    @Override
                    public void onCalculated(InstallationPlanner.StorageProjection projection) {
                        if (isAdded()) applyBar(projection.osSize);
                    }
                    @Override
                    public void onError(String error) { /* keep the last bar on error */ }
                });
    }

    private void applyBar(double systemGb) {
        double total = StorageInfo.totalGb();
        double used = StorageInfo.usedGb();
        double freeAfter = Math.max(0, StorageInfo.freeGb() - systemGb);
        if (total <= 0) total = used + systemGb + freeAfter + 0.01;
        bar.setWeightSum((float) total);
        setWeight(barUsed, (float) used);
        setWeight(barSystem, (float) systemGb);
        setWeight(barFree, (float) freeAfter);
        legend.setText(getString(R.string.k2go_legend_sys_free,
                org.appdevforall.k2go.util.ByteFormatter.humanGb(used),
                org.appdevforall.k2go.util.ByteFormatter.humanGb(systemGb),
                org.appdevforall.k2go.util.ByteFormatter.humanGb(freeAfter)));
    }

    private void setWeight(View v, float w) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
        lp.weight = w;
        v.setLayoutParams(lp);
    }

    private void tint(View v, int colorRes) {
        v.setBackgroundColor(ContextCompat.getColor(requireContext(), colorRes));
    }
}
