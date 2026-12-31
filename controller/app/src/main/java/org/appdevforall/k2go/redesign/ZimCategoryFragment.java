/*
 * ============================================================================
 * Name        : ZimCategoryFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4849. ZIM category detail (screen 2). Fixed header + fixed bottom bar;
 *               only the list scrolls. Items of one category in the selected language (merged
 *               with the 'mul' bucket), multi-select with sizes and a per-item free-space guard.
 *               Language is changeable via the label beside the title. Three views: By size and
 *               A–Z (each a bidirectional toggle) and Grouped (Wikipedia only, coverage groups
 *               with natural labels reused from the wizard's Wikipedia picker). "Add to
 *               selection" writes the checks to the cross-category cart. Reads the baked catalog.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.InstallationPlanner;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.installed.domain.InstalledSet;
import org.appdevforall.k2go.installed.domain.ZimPresence;
import org.appdevforall.k2go.installed.presentation.InstalledZimPicks;
import org.appdevforall.k2go.installed.presentation.InstalledZims;
import org.appdevforall.k2go.installed.presentation.ZimPresenceText;
import org.appdevforall.k2go.a11y.presentation.CheckRow;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.zimsearch.data.KiwixCatalogSource;
import org.appdevforall.k2go.zimsearch.domain.ZimFile;
import org.appdevforall.k2go.zimsearch.presentation.ZimLanguageName;
import org.appdevforall.k2go.zimsearch.presentation.ZimPendingPicks;
import org.appdevforall.k2go.zimsearch.presentation.ZimSearchList;
import org.appdevforall.k2go.zimsearch.presentation.ZimSearchUiState;
import org.appdevforall.k2go.zimsearch.presentation.ZimSearchViewModel;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;


public class ZimCategoryFragment extends Fragment {

    private static final String ARG_PROJECT = "project";

    public static ZimCategoryFragment newInstance(String project) {
        ZimCategoryFragment f = new ZimCategoryFragment();
        Bundle b = new Bundle();
        b.putString(ARG_PROJECT, project);
        f.setArguments(b);
        return f;
    }

    private static final class Entry {
        final String key, creator, flavour, file; final long bytes; boolean checked;
        boolean touched;   // K2GO-546: the user changed the check on this screen (a draft, not the cart)
        Entry(String key, String creator, String flavour, long bytes, String file) {
            this.key = key; this.creator = creator; this.flavour = flavour; this.bytes = bytes; this.file = file;
        }
    }

    private String project, lang;
    private JSONObject catalog;
    private final List<Entry> entries = new ArrayList<>();
    // K2GO-546: search picks of other categories or languages wait for "Add to selection" too.
    private final ZimPendingPicks pending = new ZimPendingPicks();
    private String entriesLang;   // the language that `entries` was built for
    private String view = "size";      // "size" | "name" | "group"
    private int sizeDir = -1;          // -1 largest first, +1 smallest first
    private int nameDir = 1;           // +1 A→Z, -1 Z→A
    private ZimSearchViewModel search;   // K2GO-546: the one ZIM search, shared with the landing screen
    private long freeMb = 0, totalMb = 0;
    // K2GO-678: the box read of this visit. Null until its answer is here: the rows wait for it, so a
    // file on the device never shows unchecked first.
    private InstalledSet installed;
    private int wantSeq = Integer.MAX_VALUE;

    private LinearLayout list;
    private View sortRow;
    private android.widget.EditText searchBox;
    private TextView freeLabel, count, langCurrent, langSub;
    private com.google.android.material.chip.Chip sortSize, sortName, sortGroup;
    private ProgressBar bar;
    private Button add;

    private int px(int dp) { return Math.round(dp * getResources().getDisplayMetrics().density); }
    private boolean isWiki() { return "wikipedia".equals(project); }
    private boolean isCanonical(String f) { return Arrays.asList(InstallationPlanner.CANONICAL_VARIANTS).contains(f); }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_zim_category, container, false);
        project = getArguments() != null ? getArguments().getString(ARG_PROJECT) : "";
        lang = (getActivity() instanceof SetupLibraryActivity)
                ? ((SetupLibraryActivity) getActivity()).getZimLang() : "en";

        TextView back = root.findViewById(R.id.k2go_zc_back);
        back.setText("‹ " + getString(R.string.k2go_zim_title));
        back.setOnClickListener(v -> requireActivity().getSupportFragmentManager().popBackStack());
        ((TextView) root.findViewById(R.id.k2go_zc_title)).setText(KiwixCategories.Names.of(requireContext()).title(project));

        list = root.findViewById(R.id.k2go_zc_list);
        freeLabel = root.findViewById(R.id.k2go_zc_free);
        bar = root.findViewById(R.id.k2go_zc_bar);
        add = root.findViewById(R.id.k2go_zc_add);
        sortSize = root.findViewById(R.id.k2go_zc_sort_size);
        sortName = root.findViewById(R.id.k2go_zc_sort_name);
        sortGroup = root.findViewById(R.id.k2go_zc_sort_group);
        count = root.findViewById(R.id.k2go_zc_count);   // ADFA-5033: item count, list metadata
        langCurrent = root.findViewById(R.id.k2go_zc_lang_current);
        langSub = root.findViewById(R.id.k2go_zc_lang_sub);
        root.findViewById(R.id.k2go_zc_lang_box).setOnClickListener(v -> pickLanguage());   // ADFA-5033: whole-row control

        sortRow = (View) sortSize.getParent();
        search = new ViewModelProvider(this).get(ZimSearchViewModel.class);
        search.setLanguage(lang);
        search.state().observe(getViewLifecycleOwner(), st -> { if (catalog != null) render(); });
        searchBox = root.findViewById(R.id.k2go_zc_search);
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                search.setQuery(s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        sortSize.setOnClickListener(v -> { if ("size".equals(view)) sizeDir = -sizeDir; else view = "size"; render(); });
        sortName.setOnClickListener(v -> { if ("name".equals(view)) nameDir = -nameDir; else view = "name"; render(); });
        sortGroup.setOnClickListener(v -> { view = "group"; render(); });
        sortGroup.setVisibility(isWiki() ? View.VISIBLE : View.GONE);

        // ADFA-5105: shared free-space probe instead of a per-screen StatFs copy.
        Long fb = org.appdevforall.k2go.storage.StorageProbe.freeBytes(requireContext());
        Long tb = org.appdevforall.k2go.storage.StorageProbe.totalBytes(requireContext());
        freeMb = (fb == null ? 0L : fb) / (1024L * 1024L);
        totalMb = (tb == null ? 0L : tb) / (1024L * 1024L);

        InstalledZims.get().state().observe(getViewLifecycleOwner(), snap -> {
            if (snap == null || snap.seq < wantSeq) return;
            installed = snap.set;
            dropInstalledPicks();
            if (catalog != null) render();
        });

        KiwixCatalog.getOrFetch(requireContext(), new KiwixCatalog.Listener() {
            @Override public void onReady(JSONObject c) {
                if (!isAdded()) return;
                catalog = c;
                search.setSource(new KiwixCatalogSource(c, KiwixCategories.Names.of(requireContext())));
                rebuild();
            }
            @Override public void onError(String m) { if (isAdded()) freeLabel.setText(getString(R.string.k2go_zim_unavailable)); }
        });
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        // K2GO-678: each show reads the box again (no poll); a download or a delete since the last show appears.
        // The rows of the last show wait too, so a file deleted meanwhile never shows its old state first.
        wantSeq = InstalledZims.get().refresh(requireContext(), SetupLibraryActivity.replacingSystem(this));
        if (installed != null) {
            installed = null;
            if (catalog != null) render();
        }
    }

    /** K2GO-678: a pick of a file that is on the device (or older than one there) leaves the checks and the cart. */
    private void dropInstalledPicks() {
        if (installed == null || !installed.isKnown()) return;
        for (Entry e : entries) {
            if (!ZimPresence.of(e.file, installed).canPick()) e.checked = false;
        }
        InstalledZimPicks.dropFrom(cart(), catalog, installed);
    }

    /** (Re)build the entry list for the current project + language, then render. */
    private void rebuild() {
        // The view is built again after a back from another screen or a language change: keep the checks.
        parkOwnChecks();
        entries.clear();
        entriesLang = lang;
        JSONObject data = KiwixCatalog.langData(catalog, project, lang);  // strict: this language only
        LinkedHashMap<String, Long> cart = cart();
        String prefix = project + "|" + lang + "|";
        if (data != null) {
            for (Iterator<String> it = data.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = data.optJSONObject(k);
                if (v == null) continue;
                Entry e = new Entry(k, v.optString("creator"), v.optString("flavour"), v.optLong("size", 0),
                        v.optString("file"));
                e.checked = cart.containsKey(prefix + k);
                // A search pick of this language becomes an own check after a language change.
                Boolean picked = pending.take(prefix + k);
                if (picked != null) { e.checked = picked; e.touched = true; }
                entries.add(e);
            }
        }
        dropInstalledPicks();
        render();
    }

    @SuppressWarnings("unchecked")
    private LinkedHashMap<String, Long> cart() {
        return (getActivity() instanceof SetupLibraryActivity)
                ? ((SetupLibraryActivity) getActivity()).getZimCart() : new LinkedHashMap<>();
    }

    private String langDisplay(String code) {
        return ZimLanguageName.of(requireContext(), code);
    }

    private String label(String creator, String flavour) {
        if (creator == null) creator = "";
        if (flavour == null || flavour.isEmpty()) flavour = "all";
        if (isWiki() && isCanonical(flavour)) return WikiVariants.label(requireContext(), flavour);
        boolean creatorIsProject = creator.equalsIgnoreCase(project)
                || creator.toLowerCase(Locale.ROOT).startsWith(project.toLowerCase(Locale.ROOT));
        String pf = "all".equals(flavour) ? "All" : flavour.replace('_', ' ').replace('-', ' ');
        if (creatorIsProject) return pf;
        return "all".equals(flavour) ? creator : creator + " · " + pf;
    }

    private void render() {
        langCurrent.setText(getString(R.string.k2go_zim_lang_fmt, langDisplay(lang)));
        boolean manual = (getActivity() instanceof SetupLibraryActivity)
                && ((SetupLibraryActivity) getActivity()).isZimLangManual();
        langSub.setText(manual ? R.string.k2go_zim_lang_state_manual : R.string.k2go_zim_lang_state_system);

        // K2GO-546: while searching, the list shows the results of the whole catalog, not this category.
        ZimSearchUiState st = search.state().getValue();
        boolean searching = st != null && st.searching();
        sortRow.setVisibility(searching ? View.GONE : View.VISIBLE);
        count.setVisibility(searching ? View.GONE : View.VISIBLE);   // the result list draws its own count
        if (searching) {
            if (installed == null) {
                list.removeAllViews();
                list.addView(waitSpinner());   // K2GO-678: result rows also wait for this visit's box read
            } else {
                ZimSearchList.render(requireContext(), list, st, searchActions);
            }
            updateTotals();
            return;
        }
        ZimSearchList.clearCount(list);
        // ADFA-5033: "N items" -- no language (that's the selector).
        count.setText(getString(R.string.k2go_zc_count_items, entries.size()));
        sortSize.setText(getString(R.string.k2go_zc_sort_size) + (sizeDir < 0 ? " ▼" : " ▲"));
        sortName.setText((nameDir > 0 ? getString(R.string.k2go_zc_sort_name) : getString(R.string.k2go_zc_sort_name_desc))
                + (nameDir > 0 ? " ▼" : " ▲"));
        chip(sortSize, "size".equals(view));
        chip(sortName, "name".equals(view));
        chip(sortGroup, "group".equals(view));

        list.removeAllViews();
        if (installed == null) {
            // K2GO-678: wait for the box read of this visit (0.02 to 0.4 s measured) before any row.
            list.addView(waitSpinner());
            updateTotals();
            return;
        }
        if (!installed.isKnown()) list.addView(unknownNote());
        if ("group".equals(view) && isWiki()) renderGrouped();
        else renderList();
        if (list.getChildCount() == (installed.isKnown() ? 0 : 1)) {
            TextView none = new TextView(requireContext());
            none.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            none.setText(getString(R.string.k2go_zc_none));
            none.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
            none.setPadding(0, px(16), 0, px(16));
            list.addView(none);
        }
        updateTotals();
    }

    private void renderList() {
        List<Entry> shown = new ArrayList<>(entries);
        if ("name".equals(view))
            Collections.sort(shown, (a, b) -> nameDir * label(a.creator, a.flavour).compareToIgnoreCase(label(b.creator, b.flavour)));
        else
            Collections.sort(shown, (a, b) -> sizeDir * Long.compare(a.bytes, b.bytes));
        for (Entry e : shown) addRows(e, label(e.creator, e.flavour), 0);
    }

    /** K2GO-678: the catalog row, then one row for each other version of it that is on the device. */
    private void addRows(Entry e, String labelText, int indent) {
        ZimPresence p = ZimPresence.of(e.file, installed);
        list.addView(row(e, labelText, indent, p));
        for (InstalledSet.Item v : p.otherVersions()) list.addView(versionRow(v, indent + px(28)));
    }

    /** A version of a catalog file that is on the device: checked, not a control, not counted. */
    private View versionRow(InstalledSet.Item item, int indent) {
        LinearLayout wrap = new LinearLayout(requireContext());
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = indent;
        wrap.setLayoutParams(wlp);
        LinearLayout top = new LinearLayout(requireContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(12), px(4), px(12), px(4));
        top.setMinimumHeight(px(48));
        CheckBox cb = new CheckBox(requireContext());
        cb.setChecked(true);
        cb.setEnabled(false);
        cb.setClickable(false);
        cb.setFocusable(false);
        cb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(cb);
        LinearLayout texts = new LinearLayout(requireContext());
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(requireContext());
        name.setTextAppearance(R.style.TextAppearance_K2Go_Body);
        name.setText(ZimPresenceText.month(requireContext(), ZimPresence.versionOf(item.name)));
        name.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_ink));
        texts.addView(name);
        TextView state = new TextView(requireContext());
        state.setTextAppearance(R.style.TextAppearance_K2Go_Label);
        state.setText(getString(R.string.k2go_installed_on_device));
        state.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
        texts.addView(state);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = px(8);
        top.addView(texts, tlp);
        TextView size = new TextView(requireContext());
        size.setTextAppearance(R.style.TextAppearance_K2Go_Label);
        size.setText(ByteFormatter.humanBytes(item.bytes));
        size.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
        top.addView(size);
        top.setFocusable(true);   // TalkBack reads the month, "On this device" and the size as one item
        wrap.addView(top);
        wrap.addView(hairline());
        return wrap;
    }

    private View waitSpinner() {
        android.widget.ProgressBar wait = new android.widget.ProgressBar(requireContext());
        wait.setIndeterminate(true);
        wait.setPadding(0, px(16), 0, px(16));
        return wait;
    }

    private View unknownNote() {
        TextView t = new TextView(requireContext());
        t.setTextAppearance(R.style.TextAppearance_K2Go_Caption);
        t.setText(getString(R.string.k2go_installed_unknown));
        t.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_amber_text));
        t.setPadding(0, px(8), 0, px(8));
        return t;
    }

    private void renderGrouped() {
        LinkedHashMap<String, Entry> byFlavour = new LinkedHashMap<>();
        List<Entry> topics = new ArrayList<>();
        for (Entry e : entries) {
            if (isCanonical(e.flavour)) byFlavour.put(e.flavour, e);
            else topics.add(e);
        }
        String[] covs = {"all", "top1m", "top"};
        String[] dets = {"maxi", "nopic", "mini"};
        for (String cov : covs) {
            List<Entry> present = new ArrayList<>();
            for (String det : dets) {
                Entry e = byFlavour.get(cov + "_" + det);
                if (e != null) present.add(e);
            }
            if (present.isEmpty()) continue;
            addHeader(WikiVariants.coverageName(requireContext(), cov), WikiVariants.coverageDesc(requireContext(), cov));
            for (Entry e : present)
                addRows(e, WikiVariants.detailName(requireContext(), WikiVariants.detailOf(e.flavour)), px(12));
        }
        List<Entry> t = new ArrayList<>(topics);
        if (!t.isEmpty()) {
            Collections.sort(t, (a, b) -> Long.compare(b.bytes, a.bytes));
            addHeader(getString(R.string.k2go_zc_group_topics), null);
            for (Entry e : t) addRows(e, label(e.creator, e.flavour), px(12));
        }
    }

    // K2GO-546: on this screen every pick waits for "Add to selection": a result of this category and
    // language uses the own checks, any other result the pending picks. The button counts both.
    private final ZimSearchList.Actions searchActions = new ZimSearchList.Actions() {
        @Override public void setOnlyMyLanguage(boolean on) { search.setOnlyMyLanguage(on); }
        @Override public void openCategory(String key) {
            if (key.equals(project)) { searchBox.setText(""); return; }
            // That screen owns its files now: a pick kept here could undo what the user chooses there.
            pending.dropCategory(key);
            if (getActivity() instanceof SetupLibraryActivity) ((SetupLibraryActivity) getActivity()).openZimCategory(key);
        }
        @Override public boolean isSelected(ZimFile f) {
            Entry e = ownEntry(f);
            if (e != null) return e.checked;
            return pending.isSelected(f.selectionKey(), cart().containsKey(f.selectionKey()));
        }
        @Override public void toggle(ZimFile f) {
            Entry e = ownEntry(f);
            if (e != null) {
                e.checked = !e.checked;
                e.touched = true;
            } else {
                pending.toggle(f.selectionKey(), f.bytes, cart().containsKey(f.selectionKey()));
            }
            search.refresh();
        }
        @Override public void showMore() { search.showMore(); }
        @Override public long freeBytes() { return freeMb * 1024L * 1024L; }
        @Override public ZimPresence presence(ZimFile f) {
            return installed == null ? null : ZimPresence.of(f.file, installed);
        }
    };

    /** The row of this screen for a search result, or null when the result is of another category or language. */
    private Entry ownEntry(ZimFile f) {
        if (!project.equals(f.category) || !lang.equals(f.lang)) return null;
        for (Entry e : entries) if (e.key.equals(f.entryKey)) return e;
        return null;
    }

    private void addHeader(String title, String desc) {
        LinearLayout h = new LinearLayout(requireContext());
        h.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = px(12); hlp.bottomMargin = px(4);
        h.setLayoutParams(hlp);
        TextView t = new TextView(requireContext());
        t.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        t.setText(title);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_ink));
        h.addView(t);
        if (desc != null) {
            TextView d = new TextView(requireContext());
            d.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            d.setText(desc);
            d.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
            h.addView(d);
        }
        list.addView(h);
    }

    // K2GO-385 (PR3): the sort chips use the one shared filter chip (8dp, 32dp, check when active) so
    // they stop looking different from the category/Books filter chips; the label still carries the
    // sort direction (e.g. "By size ▲").
    private void chip(com.google.android.material.chip.Chip t, boolean on) {
        K2GoFilterChip.style(t, on);
    }

    // ADFA-5033: flat list row (spec §10) — a simple line with a hairline between rows, NOT a card.
    // The only rounded/filled shape is the SELECTED row's highlight; unselected rows are plain.
    private View row(Entry e, String labelText, int indent, ZimPresence presence) {
        boolean fits = freeMb <= 0 || (e.bytes / (1024L * 1024L)) <= freeMb;
        boolean blocked = !presence.canPick();   // K2GO-678: on the device, or a newer version is
        boolean selected = e.checked && fits && !blocked;

        LinearLayout wrap = new LinearLayout(requireContext());
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = indent;
        wrap.setLayoutParams(wlp);

        LinearLayout content = new LinearLayout(requireContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(12), px(10), px(12), px(10));
        if (selected) content.setBackground(selectedHighlight());   // the one rounded/filled shape

        LinearLayout top = new LinearLayout(requireContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(px(36));

        CheckBox cb = new CheckBox(requireContext());
        cb.setChecked(selected || presence.state() == ZimPresence.State.ON_DEVICE);
        cb.setEnabled(fits && !blocked);
        cb.setClickable(false);
        cb.setFocusable(false);
        top.addView(cb);
        CheckRow.expose(content, cb);

        TextView name = new TextView(requireContext());
        name.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        name.setText(labelText);
        name.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_ink));
        if (selected) name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = px(8);
        top.addView(name, nlp);

        TextView size = new TextView(requireContext());
        size.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        size.setText(ByteFormatter.humanBytes(e.bytes));   // K2GO-546: below 1 MB shows KB, not "0 MB"
        size.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
        size.setGravity(Gravity.END);
        top.addView(size);
        content.addView(top);

        String stateLine = ZimPresenceText.stateLine(requireContext(), presence);
        if (!presence.otherVersions().isEmpty() || stateLine != null) {
            // The month of the catalog file tells it apart from the versions on the device.
            String month = ZimPresenceText.month(requireContext(), ZimPresence.versionOf(e.file));
            for (String line : stateLine == null ? new String[]{month} : new String[]{month, stateLine}) {
                TextView sub = new TextView(requireContext());
                sub.setTextAppearance(R.style.TextAppearance_K2Go_Label);
                sub.setText(line);
                sub.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                subLp.leftMargin = px(40);
                content.addView(sub, subLp);
            }
        }

        if (blocked) {
            content.setFocusable(true);   // TalkBack reads the name, the month and the state as one item
        } else if (!fits) {
            TextView warn = new TextView(requireContext());
            warn.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            warn.setText(getString(R.string.k2go_zc_nospace, ByteFormatter.humanBytes(e.bytes), gb(freeMb)));
            warn.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_amber_text));
            LinearLayout.LayoutParams warnLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            warnLp.topMargin = px(2); warnLp.leftMargin = px(36);
            content.addView(warn, warnLp);
        } else {
            content.setOnClickListener(v -> {
                e.checked = !e.checked;
                e.touched = true;
                cb.setChecked(e.checked);   // fits is true in this branch
                content.setBackground(e.checked ? selectedHighlight() : null);
                name.setTypeface(null, e.checked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                updateTotals();
            });
        }

        wrap.addView(content);
        wrap.addView(hairline());
        return wrap;
    }

    /** Rounded, subtly-filled highlight for the selected row (the only non-flat shape in the list). */
    private android.graphics.drawable.GradientDrawable selectedHighlight() {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(px(10));
        g.setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(
                ContextCompat.getColor(requireContext(), R.color.k2go_teal), 0x33));
        return g;
    }

    private View hairline() {
        View v = new View(requireContext());
        v.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.k2go_hairline));
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(1)));
        return v;
    }

    /** What "Add to selection" adds: the own checks and the pending search picks. */
    private long checkedBytes() {
        long b = 0;
        for (Entry e : entries) if (e.checked) b += e.bytes;
        return b + pending.addedBytes();
    }

    private void updateTotals() {
        // K2GO-546: labels from bytes, so a file below 1 MB does not read as "0 MB".
        long selBytes = checkedBytes();
        long sel = selBytes / (1024L * 1024L);
        long others = 0;
        String prefix = project + "|" + lang + "|";
        for (java.util.Map.Entry<String, Long> en : cart().entrySet())
            if (!en.getKey().startsWith(prefix) && !pending.isRemoved(en.getKey())) others += en.getValue();
        long othersMb = others / (1024L * 1024L);
        long used = Math.max(0, totalMb - freeMb);
        int pct = totalMb > 0 ? (int) Math.min(100, Math.round((used + othersMb + sel) * 100.0 / totalMb)) : 0;
        bar.setProgress(pct);
        freeLabel.setText(getString(R.string.k2go_zim_storage_fmt, gb(used), ByteFormatter.humanBytes(others + selBytes), gb(freeMb)));
        add.setText(getString(R.string.k2go_zc_add_fmt, ByteFormatter.humanBytes(selBytes)));
        add.setOnClickListener(v -> commit());
    }

    private void commit() {
        LinkedHashMap<String, Long> cart = cart();
        String prefix = project + "|" + lang + "|";
        Iterator<String> it = cart.keySet().iterator();
        while (it.hasNext()) if (it.next().startsWith(prefix)) it.remove();
        for (Entry e : entries) if (e.checked) cart.put(prefix + e.key, e.bytes);
        pending.applyTo(cart);
        requireActivity().getSupportFragmentManager().popBackStack();
    }

    /**
     * K2GO-546: before the list is built again, the checks that the user changed on this screen
     * become pending picks, so they still wait for "Add to selection" and are not lost. A check the
     * user did not touch is read again from the cart, so a change made on another screen shows.
     */
    private void parkOwnChecks() {
        if (entriesLang == null) return;
        LinkedHashMap<String, Long> cart = cart();
        String prefix = project + "|" + entriesLang + "|";
        for (Entry en : entries) {
            boolean inCart = cart.containsKey(prefix + en.key);
            if (en.touched && en.checked != inCart) pending.toggle(prefix + en.key, en.bytes, inCart);
        }
    }

    private void pickLanguage() {
        if (catalog == null) return;
        List<String> codes = new ArrayList<>(KiwixCatalog.languages(catalog, project));
        if (codes.isEmpty()) return;
        ZimLanguageDialog.show(requireContext(), getString(R.string.k2go_zim_change),
                codes, this::langDisplay, lang, code -> {
                    lang = code;
                    if (getActivity() instanceof SetupLibraryActivity)
                        ((SetupLibraryActivity) getActivity()).setZimLang(lang);
                    search.setLanguage(lang);
                    rebuild();
                }, getString(R.string.k2go_lang_follow_system), () -> {
                    if (getActivity() instanceof SetupLibraryActivity)
                        ((SetupLibraryActivity) getActivity()).followSystemLang();
                    lang = (getActivity() instanceof SetupLibraryActivity)
                            ? ((SetupLibraryActivity) getActivity()).getZimLang() : lang;
                    search.setLanguage(lang);
                    rebuild();
                });
    }

    private String gb(long mb) {   // ADFA-4910: one standard size formatter for the whole UI
        return org.appdevforall.k2go.util.ByteFormatter.humanMb(mb);
    }
}
