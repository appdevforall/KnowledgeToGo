package org.appdevforall.k2go.contentexchange.presentation;

import android.content.Context;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.checkbox.MaterialCheckBox;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.CheckRow;
import org.appdevforall.k2go.a11y.presentation.Fold;
import org.appdevforall.k2go.contentexchange.domain.ContentItem;
import org.appdevforall.k2go.contentexchange.domain.GroupSelection;
import org.appdevforall.k2go.util.ByteFormatter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Recycling adapter for the content manager. A single flat row list with four view
 * types: one header block (title + subtitle + storage summary), one header per app
 * group, one row per content item, and an empty-state note. Only the item rows can
 * be numerous: recycling keeps a large library (hundreds of books / many ZIMs) from
 * inflating one view per item at once, which janks and can OOM weak 32-bit devices.
 *
 * <p>Selection state is NOT held here: it lives in {@link ContentManagerViewModel};
 * the adapter reads and toggles it through {@link SelectionController}, so a rebound
 * (recycled) row always reflects the current selection.
 */
public final class ContentManagerAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** The adapter's window into the ViewModel-owned selection. */
    public interface SelectionController {
        boolean isSelected(String selectionId);

        void toggle(String selectionId);

        /** Tri-state of a group (by app): {@link GroupSelection#NONE}/{@code SOME}/{@code ALL}. */
        int groupState(String app);

        /** Select or clear every item in a group (by app). */
        void toggleGroup(String app);
    }

    static final int TYPE_HEADER = 0;
    static final int TYPE_GROUP = 1;
    static final int TYPE_ITEM = 2;
    static final int TYPE_EMPTY = 3;

    /** Every row (header, groups and their items). Stays complete across a collapse toggle. */
    private final List<Row> rows = new ArrayList<>();
    /** The rows actually shown: {@link #rows} minus the items of collapsed groups. */
    private final List<Row> shown = new ArrayList<>();
    /** Apps whose items are hidden (collapsed). Default expanded = empty. Survives a reload. */
    private final Set<String> collapsed = new HashSet<>();
    private final SelectionController selection;

    public ContentManagerAdapter(SelectionController selection) {
        this.selection = selection;
    }

    public void submit(List<Row> newRows) {
        rows.clear();
        rows.addAll(newRows);
        rebuildShown();
        notifyDataSetChanged();
    }

    /** Rebind visible rows so group headers and item checkboxes reflect a changed selection. */
    public void refreshSelectionStates() {
        notifyDataSetChanged();
    }

    /** Whether a group's items are hidden. Read by its header to pick the chevron direction. */
    boolean isCollapsed(String app) {
        return collapsed.contains(app);
    }

    /** Flips a group between expanded and collapsed and rebuilds the shown rows. */
    void toggleCollapse(String app) {
        if (app == null) {
            return;
        }
        if (!collapsed.remove(app)) {
            collapsed.add(app);
        }
        rebuildShown();
        notifyDataSetChanged();
    }

    /** Recomputes {@link #shown}: a collapsed group keeps its header but drops its item/empty rows. */
    private void rebuildShown() {
        shown.clear();
        boolean skip = false;   // inside a collapsed group (set at its header, cleared at the next one)
        for (Row row : rows) {
            if (row.type == TYPE_GROUP) {
                skip = collapsed.contains(((GroupRow) row).app);
                shown.add(row);
            } else if (skip && (row.type == TYPE_ITEM || row.type == TYPE_EMPTY)) {
                // An item, or the "No items" note, under a collapsed group: hidden. The top-level
                // empty-manager note has no preceding group, so skip is false and it still shows.
            } else {
                shown.add(row);
            }
        }
    }

    @Override
    public int getItemViewType(int position) {
        return shown.get(position).type;
    }

    @Override
    public int getItemCount() {
        return shown.size();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        // Theme the row context with Theme.K2Go so the title text-appearance attrs resolve to the
        // app's own appearances (Atkinson Hyperlegible), the same type system the XML screens use.
        Context ctx = new ContextThemeWrapper(parent.getContext(), R.style.Theme_K2Go);
        switch (viewType) {
            case TYPE_HEADER:
                return new HeaderVH(ctx);
            case TYPE_GROUP:
                return new GroupVH(ctx, selection, this);
            case TYPE_EMPTY:
                return new EmptyVH(ctx);
            default:
                return new ItemVH(ctx, selection);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = shown.get(position);
        switch (row.type) {
            case TYPE_HEADER:
                ((HeaderVH) holder).bind((HeaderRow) row);
                break;
            case TYPE_GROUP:
                ((GroupVH) holder).bind((GroupRow) row);
                break;
            case TYPE_EMPTY:
                ((EmptyVH) holder).bind((EmptyRow) row);
                break;
            default:
                ((ItemVH) holder).bind((ItemRow) row);
                break;
        }
    }

    // --- Row model (all strings resolved by the Fragment, which owns Context/resources) ---

    public abstract static class Row {
        final int type;

        Row(int type) {
            this.type = type;
        }
    }

    public static final class HeaderRow extends Row {
        final String subtitle;
        final String usedLine;
        final String freeLine;

        public HeaderRow(String subtitle, String usedLine, String freeLine) {
            super(TYPE_HEADER);
            this.subtitle = subtitle;
            this.usedLine = usedLine;
            this.freeLine = freeLine;
        }
    }

    public static final class GroupRow extends Row {
        final String app;
        final String name;
        final String meta;
        final boolean selectable;   // the group has at least one item that can be picked

        public GroupRow(String app, String name, String meta, boolean selectable) {
            super(TYPE_GROUP);
            this.app = app;
            this.name = name;
            this.meta = meta;
            this.selectable = selectable;
        }
    }

    public static final class ItemRow extends Row {
        final ContentItem item;

        public ItemRow(ContentItem item) {
            super(TYPE_ITEM);
            this.item = item;
        }
    }

    public static final class EmptyRow extends Row {
        final String text;

        public EmptyRow(String text) {
            super(TYPE_EMPTY);
            this.text = text;
        }
    }

    // --- View holders (views built programmatically, like the redesign's card rows) ---

    private static int px(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    private static RecyclerView.LayoutParams fullWidth(int topMarginPx, int bottomMarginPx) {
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMarginPx;
        lp.bottomMargin = bottomMarginPx;
        return lp;
    }

    /**
     * Builds a TextView whose appearance comes from a THEME text-appearance attr (for example
     * {@code textAppearanceTitleLarge}), not a raw Material3 style. The app theme remaps the title
     * roles to its own K2Go appearances (Atkinson Hyperlegible, with tuned sizes and weights), so
     * routing through the attr keeps these code-drawn rows on the same type system as the XML
     * screens. Color is re-applied AFTER the appearance, which would otherwise reset it.
     */
    private static TextView text(Context ctx, int appearanceAttr, int colorRes) {
        TextView tv = new TextView(ctx);
        TypedValue style = new TypedValue();
        ctx.getTheme().resolveAttribute(appearanceAttr, style, true);
        tv.setTextAppearance(style.resourceId);
        tv.setTextColor(ContextCompat.getColor(ctx, colorRes));
        return tv;
    }

    static final class HeaderVH extends RecyclerView.ViewHolder {
        private final TextView subtitle;
        private final TextView used;
        private final TextView free;

        HeaderVH(Context ctx) {
            super(new LinearLayout(ctx));
            LinearLayout root = (LinearLayout) itemView;
            root.setOrientation(LinearLayout.VERTICAL);
            root.setLayoutParams(fullWidth(px(ctx, 4), px(ctx, 4)));

            // The screen title now lives in the pinned header row (one source), so this scrolling
            // header is the intro line plus the storage card. Intro = Body (Atkinson), muted.
            subtitle = text(ctx, com.google.android.material.R.attr.textAppearanceBodyLarge, R.color.k2go_muted);
            root.addView(subtitle);

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.k2go_card_bg);
            card.setPadding(px(ctx, 16), px(ctx, 14), px(ctx, 16), px(ctx, 14));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.topMargin = px(ctx, 16);
            root.addView(card, cardLp);

            // used = value emphasis (Title, 18sp); free = supporting (Label, 14sp). Both route through
            // REMAPPED theme attrs so they are Atkinson: TitleMedium / BodyMedium are not remapped and
            // would fall back to the stock font, which is the mixed-typeface look being removed.
            used = text(ctx, com.google.android.material.R.attr.textAppearanceTitleLarge, R.color.k2go_ink);
            card.addView(used);
            free = text(ctx, com.google.android.material.R.attr.textAppearanceLabelLarge, R.color.k2go_muted);
            LinearLayout.LayoutParams freeLp = new LinearLayout.LayoutParams(-1, -2);
            freeLp.topMargin = px(ctx, 2);
            card.addView(free, freeLp);
        }

        void bind(HeaderRow row) {
            subtitle.setText(row.subtitle);
            used.setText(row.usedLine);
            free.setText(row.freeLine);
        }
    }

    static final class GroupVH extends RecyclerView.ViewHolder {
        private final MaterialCheckBox checkBox;
        private final TextView name;
        private final TextView meta;
        private final ImageView chevron;
        private final SelectionController selection;
        private final ContentManagerAdapter adapter;   // owns the collapse state (read + toggle)
        private String boundApp;

        GroupVH(Context ctx, SelectionController selection, ContentManagerAdapter adapter) {
            super(new LinearLayout(ctx));
            this.selection = selection;
            this.adapter = adapter;
            LinearLayout root = (LinearLayout) itemView;
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            // A category header: a filled tonal band (distinct in hue from the cream item cards) with
            // title-scale text, so the group reads as a header that dominates its items. M3 tonal.
            root.setBackgroundResource(R.drawable.k2go_group_header_bg);
            root.setPadding(px(ctx, 12), px(ctx, 12), px(ctx, 12), px(ctx, 12));
            root.setLayoutParams(fullWidth(px(ctx, 16), px(ctx, 8)));

            checkBox = new MaterialCheckBox(ctx);
            // Same 48dp leading slot as the item rows, so the group box sits above the item boxes.
            FrameLayout slot = new FrameLayout(ctx);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2);
            clp.gravity = Gravity.CENTER;
            slot.addView(checkBox, clp);
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(px(ctx, 48), -2);
            root.addView(slot, slotLp);

            // Category header (Title 2). textAppearanceTitleLarge resolves to TextAppearance.K2Go.Title
            // (Atkinson Hyperlegible, 18sp): the same role Connect and Clone use for their in-screen
            // section titles. No manual bold: the K2Go title style carries its own weight, and the band
            // (fill plus teal outline) carries the grouping signal, so the header sits one coherent step
            // above the item titles.
            // K2GO-678: the meta goes under the name, so a long group name ("Incomplete downloads", in
            // any language and font size) gets the full width and breaks only between words.
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            name = text(ctx, com.google.android.material.R.attr.textAppearanceTitleLarge, R.color.k2go_ink);
            texts.addView(name);

            // Group meta (item count + size): supporting Label scale. BodyMedium is not remapped and
            // would render in the stock font; LabelLarge resolves to TextAppearance.K2Go.Label (Atkinson).
            meta = text(ctx, com.google.android.material.R.attr.textAppearanceLabelLarge, R.color.k2go_muted);
            texts.addView(meta);
            root.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

            // Accordion affordance: a chevron showing whether the group is collapsed; the whole header
            // toggles it (see the root click below). Muted so the title stays the dominant element.
            chevron = new ImageView(ctx);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);   // the row is the control
            chevron.setColorFilter(ContextCompat.getColor(ctx, R.color.k2go_muted));
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(px(ctx, 24), px(ctx, 24));
            chLp.leftMargin = px(ctx, 8);
            root.addView(chevron, chLp);

            // Checkbox tap selects the whole group; its own listener consumes the tap, so it never
            // reaches the row. A tap anywhere else on the header expands or collapses the group.
            // setCheckedState() during bind fires no listener, so a recycled header stays inert.
            checkBox.setOnClickListener(v -> {
                if (boundApp != null) {
                    this.selection.toggleGroup(boundApp);
                }
            });
            root.setOnClickListener(v -> {
                if (boundApp != null) {
                    this.adapter.toggleCollapse(boundApp);
                }
            });
        }

        void bind(GroupRow row) {
            boundApp = row.app;
            // At each bind: RecyclerView can drop the delegate of a row that it recycles.
            Fold.expose(itemView, () -> !adapter.isCollapsed(boundApp));
            name.setText(row.name);
            checkBox.setContentDescription(android.text.TextUtils.join(", ", new CharSequence[]{
                    row.name, checkBox.getContext().getString(R.string.k2go_cx_select_group)}));
            meta.setText(row.meta);
            // An empty group gets a disabled box, not a live control that does nothing when tapped.
            checkBox.setEnabled(row.selectable);
            int state = row.selectable ? selection.groupState(row.app) : GroupSelection.NONE;
            checkBox.setCheckedState(state == GroupSelection.ALL
                    ? MaterialCheckBox.STATE_CHECKED
                    : state == GroupSelection.SOME
                    ? MaterialCheckBox.STATE_INDETERMINATE
                    : MaterialCheckBox.STATE_UNCHECKED);
            // Collapsed -> down chevron (more below); expanded -> up chevron (tap to close).
            chevron.setImageResource(adapter.isCollapsed(row.app)
                    ? R.drawable.ic_expand_more : R.drawable.ic_expand_less);
        }
    }

    static final class ItemVH extends RecyclerView.ViewHolder {
        private final MaterialCheckBox checkBox;
        private final TextView title;
        private final TextView size;
        private final SelectionController selection;
        private String boundId;

        ItemVH(Context ctx, SelectionController selection) {
            super(new LinearLayout(ctx));
            this.selection = selection;
            LinearLayout row = (LinearLayout) itemView;
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.k2go_card_bg);
            row.setPadding(px(ctx, 16), px(ctx, 14), px(ctx, 16), px(ctx, 14));
            row.setLayoutParams(fullWidth(0, px(ctx, 12)));

            checkBox = new MaterialCheckBox(ctx);
            // Fixed-width leading slot so every row shares one indentation (K2GO-426 convention).
            FrameLayout slot = new FrameLayout(ctx);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2);
            clp.gravity = Gravity.CENTER;
            slot.addView(checkBox, clp);
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(px(ctx, 48), -2);
            row.addView(slot, slotLp);

            // Item title, one step below the group header. textAppearanceTitleMedium is NOT remapped to
            // the app font, so route through textAppearanceBodyLarge (TextAppearance.K2Go.Body, Atkinson
            // Hyperlegible, 16sp): keeps the item on the app font and below the 18sp group title.
            title = text(ctx, com.google.android.material.R.attr.textAppearanceBodyLarge, R.color.k2go_ink);
            row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

            size = text(ctx, com.google.android.material.R.attr.textAppearanceBodySmall, R.color.k2go_muted);
            LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(-2, -2);
            szLp.leftMargin = px(ctx, 8);
            row.addView(size, szLp);

            // User taps only: setChecked() during bind does not fire OnClickListener, so a recycled
            // row never toggles the model by itself. A row tap performs the checkbox click (bigger target).
            checkBox.setOnClickListener(v -> {
                if (boundId != null) {
                    this.selection.toggle(boundId);
                }
            });
            row.setClickable(true);
            row.setOnClickListener(v -> checkBox.performClick());
        }

        void bind(ItemRow row) {
            // At each bind: RecyclerView can drop the delegate of a row that it recycles.
            CheckRow.expose(itemView, checkBox);
            ContentItem item = row.item;
            boundId = item.selectionId();
            title.setText(item.title().isEmpty() ? item.localRef() : item.title());
            size.setText(sizeText(size.getContext(), item));
            checkBox.setChecked(selection.isSelected(boundId));
        }
    }

    static final class EmptyVH extends RecyclerView.ViewHolder {
        private final TextView tv;

        EmptyVH(Context ctx) {
            super(text(ctx, com.google.android.material.R.attr.textAppearanceBodySmall, R.color.k2go_muted));
            tv = (TextView) itemView;
            tv.setLayoutParams(fullWidth(0, px(ctx, 12)));
        }

        void bind(EmptyRow row) {
            tv.setText(row.text);
        }
    }
    /** K2GO-678: an incomplete download says if a download still holds it; a delete stops that download. */
    static String sizeText(android.content.Context ctx, ContentItem item) {
        String bytes = ByteFormatter.humanBytes(item.bytes());
        if (item.isComplete()) return bytes;
        // aria2 reserves the full size at the start, so the size alone does not say how much is done
        int p = item.percent();
        String done = p >= 0 && p <= 100
                ? java.text.NumberFormat.getPercentInstance(ctx.getResources().getConfiguration().getLocales().get(0))
                        .format(p / 100.0)
                : null;
        switch (item.kind()) {   // the dash-node job phases; any other (error, none) is a stopped file
            case "queued": case "downloading": case "indexing": case "processing":
                return done == null ? ctx.getString(R.string.k2go_cx_incomplete_downloading, bytes)
                        : ctx.getString(R.string.k2go_cx_incomplete_downloading_pct, bytes, done);
            case "paused":
                return done == null ? ctx.getString(R.string.k2go_cx_incomplete_paused, bytes)
                        : ctx.getString(R.string.k2go_cx_incomplete_paused_pct, bytes, done);
            default:
                return bytes;
        }
    }
}
