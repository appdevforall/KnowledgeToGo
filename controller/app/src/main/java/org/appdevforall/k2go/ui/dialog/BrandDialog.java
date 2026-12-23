package org.appdevforall.k2go.ui.dialog;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;

import org.appdevforall.k2go.R;

/**
 * Branded dialog (ADFA-4638). Single presentation-layer component that gives every app dialog
 * the card look of the Share tutorial: rounded card, brand surface, a full-width filled primary
 * button (blue, or red for destructive), and plain-text secondary buttons.
 *
 * <p>Fluent API shaped like {@code AlertDialog.Builder} so migrating call sites is mechanical.
 * Supports title, message or a custom content view, up to three buttons with roles, cancelable
 * and dismiss-on-positive control, and a {@link Handle} for sites that update the dialog after
 * showing (e.g. OTA progress). No domain/data dependencies -- pure UI.
 */
public final class BrandDialog {

    public enum Role { PRIMARY, DESTRUCTIVE }

    public interface OnClick { void onClick(); }

    /** Positive callback for a dialog carrying a checkbox — {@code checked} is its final state. */
    public interface OnConfirm { void onConfirm(boolean checked); }

    public static final class Handle {
        private final AlertDialog dialog;
        private final Button positive;
        private final Button negative;
        private final FrameLayout content;

        Handle(AlertDialog dialog, Button positive, Button negative, FrameLayout content) {
            this.dialog = dialog;
            this.positive = positive;
            this.negative = negative;
            this.content = content;
        }

        public AlertDialog getDialog() { return dialog; }
        public Button getPositiveButton() { return positive; }
        public Button getNegativeButton() { return negative; }
        public void dismiss() { dialog.dismiss(); }
        public void show() { dialog.show(); }

        public void setContent(@NonNull View view) {
            content.removeAllViews();
            content.addView(view);
            content.setVisibility(View.VISIBLE);
        }
    }

    private final Context context;
    private CharSequence title;
    private CharSequence message;
    private View contentView;
    private CharSequence positiveText;
    private Role positiveRole = Role.PRIMARY;
    private OnClick positiveClick;
    private CharSequence negativeText;
    private OnClick negativeClick;
    private CharSequence neutralText;
    private OnClick neutralClick;
    @ColorRes private int neutralColorRes;
    private boolean cancelable = true;
    private OnClick cancelClick;
    private boolean dismissOnPositive = true;
    private boolean dismissOnNeutral = true;
    private int iconRes;        // 0 = no leading title icon
    private int iconTintRes;    // 0 = no tint
    private OnConfirm positiveConfirm;
    private CharSequence checkboxLabel;
    private boolean checkboxChecked;
    private boolean checkboxRequired;
    private CharSequence checkboxRequiredMessage;

    public BrandDialog(@NonNull Context context) {
        this.context = context;
    }

    public BrandDialog setTitle(@Nullable CharSequence title) {
        this.title = title;
        return this;
    }

    public BrandDialog setTitle(@StringRes int title) {
        this.title = context.getString(title);
        return this;
    }

    public BrandDialog setMessage(@Nullable CharSequence message) {
        this.message = message;
        return this;
    }

    public BrandDialog setMessage(@StringRes int message) {
        this.message = context.getString(message);
        return this;
    }

    public BrandDialog setContentView(@Nullable View view) {
        this.contentView = view;
        return this;
    }

    /**
     * Add an optional checkbox under the message. Its final state is delivered to the positive
     * {@link OnConfirm}. It sits in the same inset column as the title/message, so call sites no
     * longer hand-build a padded holder to line it up.
     */
    public BrandDialog setCheckbox(@NonNull CharSequence label, boolean checked) {
        this.checkboxLabel = label;
        this.checkboxChecked = checked;
        return this;
    }

    public BrandDialog setCheckbox(@StringRes int label, boolean checked) {
        return setCheckbox(context.getString(label), checked);
    }

    /**
     * Make the checkbox a gate: the positive action is blocked until it is ticked, with
     * {@code messageWhenUnchecked} shown inline under the checkbox.
     */
    public BrandDialog requireCheckbox(@NonNull CharSequence messageWhenUnchecked) {
        this.checkboxRequired = true;
        this.checkboxRequiredMessage = messageWhenUnchecked;
        return this;
    }

    public BrandDialog requireCheckbox(@StringRes int messageWhenUnchecked) {
        return requireCheckbox(context.getString(messageWhenUnchecked));
    }

    /** Positive button that receives the checkbox's final state. */
    public BrandDialog setPositive(@NonNull CharSequence text, @NonNull Role role, @Nullable OnConfirm confirm) {
        this.positiveText = text;
        this.positiveRole = role;
        this.positiveConfirm = confirm;
        return this;
    }

    public BrandDialog setPositive(@StringRes int text, @NonNull Role role, @Nullable OnConfirm confirm) {
        return setPositive(context.getString(text), role, confirm);
    }

    public BrandDialog setDestructive(@NonNull CharSequence text, @Nullable OnConfirm confirm) {
        return setPositive(text, Role.DESTRUCTIVE, confirm);
    }

    public BrandDialog setDestructive(@StringRes int text, @Nullable OnConfirm confirm) {
        return setPositive(context.getString(text), Role.DESTRUCTIVE, confirm);
    }

    public BrandDialog setPositive(@NonNull CharSequence text, @NonNull Role role, @Nullable OnClick click) {
        this.positiveText = text;
        this.positiveRole = role;
        this.positiveClick = click;
        return this;
    }

    public BrandDialog setPositive(@StringRes int text, @NonNull Role role, @Nullable OnClick click) {
        return setPositive(context.getString(text), role, click);
    }

    public BrandDialog setPositive(@NonNull CharSequence text, @Nullable OnClick click) {
        return setPositive(text, Role.PRIMARY, click);
    }

    public BrandDialog setPositive(@StringRes int text, @Nullable OnClick click) {
        return setPositive(context.getString(text), Role.PRIMARY, click);
    }

    public BrandDialog setDestructive(@NonNull CharSequence text, @Nullable OnClick click) {
        return setPositive(text, Role.DESTRUCTIVE, click);
    }

    public BrandDialog setDestructive(@StringRes int text, @Nullable OnClick click) {
        return setPositive(context.getString(text), Role.DESTRUCTIVE, click);
    }

    public BrandDialog setNegative(@NonNull CharSequence text, @Nullable OnClick click) {
        this.negativeText = text;
        this.negativeClick = click;
        return this;
    }

    public BrandDialog setNegative(@StringRes int text, @Nullable OnClick click) {
        return setNegative(context.getString(text), click);
    }

    public BrandDialog setNeutral(@NonNull CharSequence text, @Nullable OnClick click) {
        this.neutralText = text;
        this.neutralClick = click;
        return this;
    }

    public BrandDialog setNeutral(@StringRes int text, @Nullable OnClick click) {
        return setNeutral(context.getString(text), click);
    }

    /** K2GO-552: the neutral button in a colour token instead of muted, e.g. {@code k2go_warn_ink} for
     *  a choice that is allowed but not advised ("Don't show again"). */
    public BrandDialog setNeutralColor(@ColorRes int colorRes) {
        this.neutralColorRes = colorRes;
        return this;
    }

    public BrandDialog setCancelable(boolean cancelable) {
        this.cancelable = cancelable;
        return this;
    }

    /** Called when the dialog is canceled (back button or tap-outside), not when a button dismisses it.
     *  Lets a caller react to a bail-out without reaching into the underlying dialog. */
    public BrandDialog setOnCancel(@Nullable OnClick cancelClick) {
        this.cancelClick = cancelClick;
        return this;
    }

    public BrandDialog setDismissOnPositive(boolean dismissOnPositive) {
        this.dismissOnPositive = dismissOnPositive;
        return this;
    }

    /** Keep the dialog open when the neutral (tertiary) button is tapped -- e.g. "Report the problem",
     *  which sends feedback but must leave the two real choices (recover / close) on screen. */
    public BrandDialog setDismissOnNeutral(boolean dismissOnNeutral) {
        this.dismissOnNeutral = dismissOnNeutral;
        return this;
    }

    /** Optional leading state icon beside the title (e.g. a clay error icon). tintRes 0 leaves the
     *  drawable's own colour. */
    public BrandDialog setIcon(@DrawableRes int iconRes, @ColorRes int tintRes) {
        this.iconRes = iconRes;
        this.iconTintRes = tintRes;
        return this;
    }

    public Handle create() {
        View root = LayoutInflater.from(context).inflate(R.layout.dialog_brand, null, false);
        TextView titleView = root.findViewById(R.id.brand_dialog_title);
        TextView messageView = root.findViewById(R.id.brand_dialog_message);
        FrameLayout contentHost = root.findViewById(R.id.brand_dialog_content);
        Button positive = root.findViewById(R.id.brand_dialog_positive);
        Button neutral = root.findViewById(R.id.brand_dialog_neutral);
        Button negative = root.findViewById(R.id.brand_dialog_negative);

        ImageView iconView = root.findViewById(R.id.brand_dialog_icon);
        if (iconRes != 0) {
            iconView.setImageResource(iconRes);
            if (iconTintRes != 0) {
                iconView.setColorFilter(ContextCompat.getColor(context, iconTintRes));
            }
            iconView.setVisibility(View.VISIBLE);
        }
        if (title != null) {
            titleView.setText(title);
            titleView.setVisibility(View.VISIBLE);
        }
        if (message != null) {
            messageView.setText(message);
            messageView.setVisibility(View.VISIBLE);
        }
        final MaterialCheckBox checkbox;
        final TextView checkboxError;
        if (contentView != null || checkboxLabel != null) {
            LinearLayout column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            if (contentView != null) {
                column.addView(contentView);
            }
            MaterialCheckBox cb = null;
            TextView err = null;
            if (checkboxLabel != null) {
                cb = new MaterialCheckBox(context);
                cb.setText(checkboxLabel);
                cb.setChecked(checkboxChecked);
                // brand_dialog_content already sits at the card's content inset, so clearing the box's
                // own start padding lines it up with the title/message above — no per-call holder.
                cb.setPaddingRelative(0, cb.getPaddingTop(), cb.getPaddingEnd(), cb.getPaddingBottom());
                column.addView(cb);
                if (checkboxRequired && checkboxRequiredMessage != null) {
                    err = new TextView(context);
                    err.setText(checkboxRequiredMessage);
                    err.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
                    err.setTextColor(ContextCompat.getColor(context, R.color.k2go_clay));   // after the appearance, which overrides color
                    err.setPadding(0, Math.round(4 * context.getResources().getDisplayMetrics().density), 0, 0);
                    err.setVisibility(View.GONE);
                    column.addView(err);
                    final TextView errRef = err;
                    cb.setOnCheckedChangeListener((b, isChecked) -> {
                        if (isChecked) {
                            errRef.setVisibility(View.GONE);
                        }
                    });
                }
            }
            contentHost.removeAllViews();
            contentHost.addView(column);
            contentHost.setVisibility(View.VISIBLE);
            checkbox = cb;
            checkboxError = err;
        } else {
            checkbox = null;
            checkboxError = null;
        }

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setView(root)
                .setCancelable(cancelable)
                .create();
        if (cancelClick != null) {
            dialog.setOnCancelListener(d -> cancelClick.onClick());
        }
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        // A destructive positive uses the app's destructive button STYLE (outlined clay, from the design
        // tokens) rather than a red tint — rebuilt via the shared ThemeOverlay, the same role-switch the
        // rest of the app's buttons use (ADFA-5346). A primary keeps the filled style from the layout.
        if (positiveRole == Role.DESTRUCTIVE) {
            android.view.ViewGroup parent = (android.view.ViewGroup) positive.getParent();
            int index = parent.indexOfChild(positive);
            android.view.ViewGroup.LayoutParams lp = positive.getLayoutParams();
            MaterialButton destructive = new MaterialButton(
                    new android.view.ContextThemeWrapper(context, R.style.ThemeOverlay_K2Go_Button_Destructive), null);
            destructive.setId(R.id.brand_dialog_positive);
            destructive.setLayoutParams(lp);
            parent.removeViewAt(index);
            parent.addView(destructive, index);
            positive = destructive;
        }
        if (positiveText != null) {
            positive.setText(positiveText);
            positive.setVisibility(View.VISIBLE);
            positive.setOnClickListener(v -> {
                if (checkbox != null && checkboxRequired && !checkbox.isChecked()) {
                    if (checkboxError != null) {
                        checkboxError.setVisibility(View.VISIBLE);
                        // K2GO-643: the text part scrolls; bring the reason into view (after its layout).
                        checkboxError.post(() -> checkboxError.requestRectangleOnScreen(
                                new android.graphics.Rect(0, 0, checkboxError.getWidth(), checkboxError.getHeight())));
                    }
                    return;   // gate: keep the dialog open, fire nothing, until the box is ticked
                }
                // Run the action BEFORE dismissing (the conventional MaterialAlertDialog order), so a
                // caller that reacts to the dialog closing — e.g. the notification activity finishing via
                // its onDismiss listener — cannot race ahead of the action it triggered.
                if (positiveConfirm != null) {
                    positiveConfirm.onConfirm(checkbox != null && checkbox.isChecked());
                } else if (positiveClick != null) {
                    positiveClick.onClick();
                }
                if (dismissOnPositive) {
                    dialog.dismiss();
                }
            });
        }
        if (neutralText != null) {
            neutral.setText(neutralText);
            if (neutralColorRes != 0) neutral.setTextColor(ContextCompat.getColor(context, neutralColorRes));
            neutral.setVisibility(View.VISIBLE);
            neutral.setOnClickListener(v -> {
                if (neutralClick != null) {
                    neutralClick.onClick();
                }
                if (dismissOnNeutral) {
                    dialog.dismiss();
                }
            });
        }
        if (negativeText != null) {
            negative.setText(negativeText);
            negative.setVisibility(View.VISIBLE);
            negative.setOnClickListener(v -> {
                dialog.dismiss();
                if (negativeClick != null) {
                    negativeClick.onClick();
                }
            });
        }

        return new Handle(dialog, positive, negative, contentHost);
    }

    public Handle show() {
        Handle h = create();
        h.show();
        return h;
    }
}
