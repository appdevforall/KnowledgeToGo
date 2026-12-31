/*
 * ============================================================================
 * Name        : ZimSearchList.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. Draws the search results of a ZIM screen: the language filter,
 *               the matching categories, the matching files and "Load more". The same view on
 *               the categories screen and on the screen of one category.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.presentation;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.redesign.KiwixCategories;
import org.appdevforall.k2go.redesign.ZimItemLabel;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.zimsearch.domain.ZimCategory;
import org.appdevforall.k2go.zimsearch.domain.ZimFile;
import org.appdevforall.k2go.zimsearch.domain.ZimSearchResult;

/**
 * The screen gives the state and the actions; the selection stays with the screen. The only thing
 * kept between draws is the count view (a tag on the list), so TalkBack can read its changes.
 */
public final class ZimSearchList {
    private ZimSearchList() {}

    /** What a screen does when the user acts on a result. */
    public interface Actions {
        void setOnlyMyLanguage(boolean on);
        void openCategory(String categoryKey);
        boolean isSelected(ZimFile file);
        void toggle(ZimFile file);
        void showMore();
        /** Free bytes on the phone, or 0 when not known (then every file can be picked). */
        long freeBytes();
        /** K2GO-678: is the file on the device. Null = not asked; the row then shows no state. */
        default org.appdevforall.k2go.installed.domain.ZimPresence presence(ZimFile file) { return null; }
    }

    public static void render(Context ctx, LinearLayout list, ZimSearchUiState s, Actions actions) {
        keepScroll(list);
        list.removeAllViews();
        ZimSearchResult r = s.result;
        if (r == null) return;

        TextView count = countView(ctx, list);
        list.addView(summaryRow(ctx, s, actions, count));
        // Set the text only after the view is on the screen, so TalkBack reads the change.
        String countText = ctx.getString(R.string.k2go_zsearch_count, s.resultCount());
        if (!countText.contentEquals(count.getText())) count.setText(countText);

        if (r.isEmpty()) {
            TextView none = K2GoText.body(ctx, ctx.getString(R.string.k2go_zim_no_matches), R.color.k2go_muted);
            none.setPadding(0, dp(ctx, 16), 0, dp(ctx, 16));
            list.addView(none);
            return;
        }

        if (!r.categories.isEmpty()) {
            list.addView(header(ctx, ctx.getString(R.string.k2go_zsearch_hdr_categories)));
            for (ZimCategory c : r.categories) list.addView(categoryRow(ctx, c, actions));
        }
        if (!r.files.isEmpty()) {
            list.addView(header(ctx, ctx.getString(R.string.k2go_zsearch_hdr_files)));
            KiwixCategories.Names names = KiwixCategories.Names.of(ctx);
            for (ZimFile f : r.files) list.addView(fileRow(ctx, f, names, actions));
        }
        if (r.hasMoreFiles()) {
            MaterialButton more = new MaterialButton(ctx, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            more.setText(R.string.k2go_books_load_more);
            more.setMinHeight(dp(ctx, 48));
            more.setOnClickListener(v -> actions.showMore());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(ctx, 12);
            lp.bottomMargin = dp(ctx, 12);
            list.addView(more, lp);
        }
    }

    /**
     * One line above the results: the language check box on the left (60%, when it shows) and the
     * result count on the right (40%). The fixed split keeps the two texts apart in every language.
     */
    private static View summaryRow(Context ctx, ZimSearchUiState s, Actions actions, TextView count) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(ctx, 4);
        row.setLayoutParams(rlp);

        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f);
        if (s.showLanguageFilter()) {
            row.setMinimumHeight(dp(ctx, 48));   // the touch target of the check box; no extra room without it
            MaterialCheckBox box = new MaterialCheckBox(ctx);
            box.setText(ctx.getString(R.string.k2go_zsearch_only_lang_fmt, ZimLanguageName.of(ctx, s.language)));
            K2GoText.apply(box, R.style.TextAppearance_K2Go_Label, R.color.k2go_ink, false);
            box.setMinHeight(dp(ctx, 48));
            box.setChecked(s.onlyMyLanguage);
            box.setOnCheckedChangeListener((b, on) -> actions.setOnlyMyLanguage(on));
            row.addView(box, left);
        } else {
            // An empty place with no height: a plain View with wrap_content takes all the height it can.
            row.addView(new View(ctx), new LinearLayout.LayoutParams(0, 0, 0.6f));
        }

        if (count.getParent() instanceof ViewGroup) ((ViewGroup) count.getParent()).removeView(count);
        row.addView(count, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.4f));
        return row;
    }

    /**
     * The one count view of this list. TalkBack reads a live region only when the text of a view
     * that is already on the screen changes, so the list keeps the same view across redraws.
     */
    private static TextView countView(Context ctx, LinearLayout list) {
        Object kept = list.getTag(R.id.k2go_zsearch_count_view);
        if (kept instanceof TextView) return (TextView) kept;
        TextView count = text(ctx, "", R.style.TextAppearance_K2Go_Label, R.color.k2go_muted);
        count.setGravity(Gravity.END);
        ViewCompat.setAccessibilityLiveRegion(count, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        list.setTag(R.id.k2go_zsearch_count_view, count);
        return count;
    }

    /** The search box is empty: the next search has a new count, also when the number is the same. */
    public static void clearCount(LinearLayout list) {
        Object kept = list.getTag(R.id.k2go_zsearch_count_view);
        if (kept instanceof TextView) ((TextView) kept).setText("");
    }

    private static TextView header(Context ctx, String label) {
        TextView t = K2GoText.sectionLabel(ctx, label);
        t.setPadding(0, dp(ctx, 16), 0, dp(ctx, 8));
        ViewCompat.setAccessibilityHeading(t, true);
        return t;
    }

    private static View categoryRow(Context ctx, ZimCategory c, Actions actions) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 56));
        row.setPadding(0, dp(ctx, 8), 0, dp(ctx, 8));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(ctx, c.title, R.style.TextAppearance_K2Go_Body,
                R.color.k2go_ink);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        texts.addView(title);
        texts.addView(text(ctx, c.subtitle, R.style.TextAppearance_K2Go_Label,
                R.color.k2go_muted));
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView chevron = text(ctx, "\u203A", R.style.TextAppearance_K2Go_Body,
                R.color.k2go_muted);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chevron.setPadding(dp(ctx, 10), 0, 0, 0);
        row.addView(chevron);
        row.setOnClickListener(v -> actions.openCategory(c.key));
        return withHairline(ctx, row);
    }

    private static View fileRow(Context ctx, ZimFile f, KiwixCategories.Names names, Actions actions) {
        long free = actions.freeBytes();
        boolean fits = free <= 0 || f.bytes <= free;
        org.appdevforall.k2go.installed.domain.ZimPresence presence = actions.presence(f);
        boolean blocked = presence != null && !presence.canPick();   // K2GO-678: on the device already
        boolean onDevice = presence != null
                && presence.state() == org.appdevforall.k2go.installed.domain.ZimPresence.State.ON_DEVICE;
        boolean selected = blocked ? onDevice : actions.isSelected(f);
        boolean enabled = !blocked && (fits || selected);   // a picked file that no longer fits can still be removed

        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
        content.setMinimumHeight(dp(ctx, 56));
        if (selected && !blocked) content.setBackground(highlight(ctx));

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        CheckBox cb = new CheckBox(ctx);
        cb.setChecked(selected);
        cb.setEnabled(enabled);
        cb.setClickable(false);
        cb.setFocusable(false);
        cb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(cb);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(ctx, ZimItemLabel.of(names, f.category, f.creator, f.flavour),
                R.style.TextAppearance_K2Go_Body, R.color.k2go_ink);
        if (selected && !blocked) name.setTypeface(name.getTypeface(), Typeface.BOLD);
        texts.addView(name);
        texts.addView(text(ctx, ZimLanguageName.of(ctx, f.lang),
                R.style.TextAppearance_K2Go_Label, R.color.k2go_muted));
        String state = org.appdevforall.k2go.installed.presentation.ZimPresenceText.stateLine(ctx, presence);
        if (state != null) {
            texts.addView(text(ctx, state, R.style.TextAppearance_K2Go_Label, R.color.k2go_muted));
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(ctx, 8);
        top.addView(texts, tlp);

        TextView size = text(ctx, ByteFormatter.humanBytes(f.bytes),
                R.style.TextAppearance_K2Go_Label, R.color.k2go_muted);
        size.setGravity(Gravity.END);
        top.addView(size);
        content.addView(top);

        if (!fits && !blocked) {
            TextView warn = text(ctx, ctx.getString(R.string.k2go_zc_nospace,
                    ByteFormatter.humanBytes(f.bytes), ByteFormatter.humanBytes(free)),
                    R.style.TextAppearance_K2Go_Caption, R.color.k2go_amber_text);
            warn.setPadding(dp(ctx, 36), dp(ctx, 2), 0, 0);
            content.addView(warn);
        }
        if (enabled) content.setOnClickListener(v -> actions.toggle(f));
        // The row is the control: TalkBack reads it as one check box with its state.
        content.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(CheckBox.class.getName());
                info.setCheckable(true);
                info.setChecked(selected);
                info.setEnabled(enabled);
            }
        });
        return withHairline(ctx, content);
    }

    private static View withHairline(Context ctx, View row) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row);
        View line = new View(ctx);
        line.setBackgroundColor(ContextCompat.getColor(ctx, R.color.k2go_hairline));
        wrap.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1)));
        return wrap;
    }

    private static GradientDrawable highlight(Context ctx) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 12));
        g.setColor(ColorUtils.setAlphaComponent(ContextCompat.getColor(ctx, R.color.k2go_teal), 0x33));
        return g;
    }

    private static TextView text(Context ctx, String s, int k2goStyle, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        K2GoText.apply(t, k2goStyle, color, false);
        return t;
    }

    private static int dp(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * The list is drawn again after each change (a check, Load more). Keep the screen where the
     * user is, so the new rows of Load more show below the button and a tap does not move the page.
     */
    private static void keepScroll(View list) {
        for (ViewParent p = list.getParent(); p != null; p = p.getParent()) {
            if (p instanceof ScrollView) {
                ScrollView sv = (ScrollView) p;
                int y = sv.getScrollY();
                sv.post(() -> sv.scrollTo(0, y));
                return;
            }
        }
    }
}
