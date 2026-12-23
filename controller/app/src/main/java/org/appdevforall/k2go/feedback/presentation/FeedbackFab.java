package org.appdevforall.k2go.feedback.presentation;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

/**
 * Draggable feedback FAB with position persistence, recycled from Code On the Go's
 * FeedbackButtonManager. Distinguishes a tap (fires {@code onTap}) from a drag (moves
 * the button and stores its position as normalized ratios). ADFA-4538.
 */
public final class FeedbackFab {

    private static final String PREFS = "iiab_delivery";
    private static final String KEY_X = "fab_x_ratio";
    private static final String KEY_Y = "fab_y_ratio";
    /** K2GO-269: the gap a dragged or restored FAB keeps from every screen edge (the layout margin). */
    private static final float EDGE_DP = 16f;

    /**
     * K2GO-643: clears the tallest fixed button bar (storage line, progress and one button) at the normal
     * font size, and what the bar grows by at a font of 200% (measured: 205dp on Android 16).
     */
    private static final int BUTTON_BAR_DP = 140;
    private static final int BUTTON_BAR_GROWTH_DP = 70;

    private FeedbackFab() {
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(FloatingActionButton fab, Runnable onTap) {
        attach(fab, onTap, 0f, 0f);
    }

    /**
     * K2GO-406: {@code topExclusionDp}/{@code bottomExclusionDp} reserve a top and a bottom strip
     * the dragged (and restored) FAB cannot enter, so it never rests over a screen's top-right help
     * icon or its primary bottom CTA. Scoped per install site: screens without those affordances
     * pass 0 and keep the full drag range.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void attach(FloatingActionButton fab, Runnable onTap,
                              float topExclusionDp, float bottomExclusionDp) {
        if (fab == null) {
            return;
        }
        final Context ctx = fab.getContext();
        final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        final float density = ctx.getResources().getDisplayMetrics().density;
        // K2GO-269: the compact FAB has no shadow padding, so keep the layout margin from every edge.
        final float edgePx = EDGE_DP * density;
        final float topPx = Math.max(topExclusionDp * density, edgePx);
        final float botPx = Math.max(bottomExclusionDp * density, edgePx);
        final Limits limits = new Limits(edgePx, topPx, botPx);

        fab.post(() -> applySaved(fab, limits));
        fab.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> applySaved(fab, limits));
        clearSystemBars(fab, limits);

        fab.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, dX, dY;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        dX = v.getX() - e.getRawX();
                        dY = v.getY() - e.getRawY();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > slop) {
                            dragging = true;
                        }
                        if (dragging) {
                            ViewGroup parent = (ViewGroup) v.getParent();
                            if (parent == null) {
                                return true;
                            }
                            v.setX(limits.x(e.getRawX() + dX, parent, v));
                            v.setY(limits.y(e.getRawY() + dY, parent, v));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            savePosition(fab);
                        } else {
                            v.performClick();
                            if (onTap != null) {
                                onTap.run();
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private static float clamp(float v, float lo, float hi) {
        if (hi < lo) {
            return lo;
        }
        return Math.max(lo, Math.min(v, hi));
    }

    /**
     * K2GO-643: the area where the button can be: inside the padding of the parent, off the system bars
     * that this padding does not clear, and off the strips that the screen keeps free.
     */
    private static final class Limits {
        final float edgePx, topPx, bottomPx;
        /** The part of the system bars that the padding of the parent does not clear. */
        final android.graphics.Rect bars = new android.graphics.Rect();

        Limits(float edgePx, float topPx, float bottomPx) {
            this.edgePx = edgePx;
            this.topPx = topPx;
            this.bottomPx = bottomPx;
        }

        float x(float wanted, View parent, View v) {
            return within(wanted, parent.getWidth(), v.getWidth(),
                    parent.getPaddingLeft() + bars.left + edgePx, parent.getPaddingRight() + bars.right + edgePx);
        }

        float y(float wanted, View parent, View v) {
            return within(wanted, parent.getHeight(), v.getHeight(),
                    parent.getPaddingTop() + bars.top + topPx, parent.getPaddingBottom() + bars.bottom + bottomPx);
        }
    }

    /** Pure rule: the position nearest to {@code wanted} that keeps both strips free; the first strip wins. */
    static float within(float wanted, int parentSize, int viewSize, float before, float after) {
        return clamp(wanted, before, parentSize - after - viewSize);
    }

    private static void applySaved(FloatingActionButton fab, Limits limits) {
        ViewGroup parent = (ViewGroup) fab.getParent();
        if (parent == null || parent.getWidth() == 0 || parent.getHeight() == 0) {
            return;
        }
        SharedPreferences p = fab.getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        float xr = p.getFloat(KEY_X, -1f);
        float yr = p.getFloat(KEY_Y, -1f);
        if (xr < 0 || yr < 0) {
            return;
        }
        float availX = parent.getWidth() - fab.getWidth();
        float availY = parent.getHeight() - fab.getHeight();
        // K2GO-406: a restored position has the same limits as the drag.
        fab.setX(limits.x(xr * availX, parent, fab));
        fab.setY(limits.y(yr * availY, parent, fab));
    }

    private static void savePosition(FloatingActionButton fab) {
        ViewGroup parent = (ViewGroup) fab.getParent();
        if (parent == null) {
            return;
        }
        float availX = parent.getWidth() - fab.getWidth();
        float availY = parent.getHeight() - fab.getHeight();
        if (availX <= 0 || availY <= 0) {
            return;
        }
        fab.getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat(KEY_X, clamp(fab.getX() / availX, 0, 1))
                .putFloat(KEY_Y, clamp(fab.getY() / availY, 0, 1))
                .apply();
    }

    /** ADFA-4932: add the draggable feedback FAB to any activity's content root (no per-layout
     *  edit) and wire tap -> screenshot -> email. Reusable across the redesign screens. Idempotent. */
    public static void installOn(android.app.Activity activity, String screenTag) {
        installOn(activity, screenTag, 16, 0, 0);   // default: flush to the bottom (no bottom nav)
    }

    /** ADFA-4932: {@code bottomMarginDp} lets screens with a bottom nav (LibraryActivity) lift the
     *  FAB clear of it; nav-less screens pass the default 16dp. */
    public static void installOn(android.app.Activity activity, String screenTag, int bottomMarginDp) {
        installOn(activity, screenTag, bottomMarginDp, 0, 0);
    }

    /**
     * K2GO-269: the one placement for every setup-wizard screen. The wizard spans WizardActivity
     * (welcome, permissions) and SetupLibraryActivity (library steps), and both show a top-right help
     * icon and a bottom CTA cluster. One method, so the FAB does not drop back over the CTA when the
     * wizard moves to the next activity.
     */
    public static void installOnWizard(android.app.Activity activity, String screenTag) {
        int bar = buttonBarDp(activity);
        installOn(activity, screenTag, bar, 72, bar);
    }

    /** K2GO-643: for the screens with a fixed button bar and no help icon, so the FAB stays off the bar. */
    public static void installAboveButtonBar(android.app.Activity activity, String screenTag) {
        int bar = buttonBarDp(activity);
        installOn(activity, screenTag, bar, 0, bar);
    }

    private static int buttonBarDp(Context ctx) {
        return buttonBarDp(ctx.getResources().getConfiguration().fontScale);
    }

    /** Pure rule: the space for the button bar grows with the font size of the phone. */
    static int buttonBarDp(float fontScale) {
        return BUTTON_BAR_DP + Math.round(BUTTON_BAR_GROWTH_DP * Math.max(0f, fontScale - 1f));
    }

    /** K2GO-406: {@code topExclusionDp}/{@code bottomExclusionDp} keep the draggable FAB clear of a
     *  screen's top-right help icon and its primary bottom CTA (the wizard needs both). 0 keeps the
     *  full drag range. */
    public static void installOn(android.app.Activity activity, String screenTag, int bottomMarginDp,
                                 int topExclusionDp, int bottomExclusionDp) {
        android.view.ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) {
            return;
        }
        // K2GO-486: the screen keeps where its button goes, so refresh can add it again later.
        root.setTag(org.appdevforall.k2go.R.id.fab_feedback_placement,
                new Placement(screenTag, bottomMarginDp, topExclusionDp, bottomExclusionDp));
        refresh(activity);
    }

    /**
     * K2GO-486: adds or removes the button on this screen to match the choice in Settings > Send
     * feedback. A screen that did not call {@code installOn} gets no button.
     */
    public static void refresh(android.app.Activity activity) {
        android.view.ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) {
            return;
        }
        Object placement = root.getTag(org.appdevforall.k2go.R.id.fab_feedback_placement);
        if (!(placement instanceof Placement)) {
            return;
        }
        View fab = root.findViewById(org.appdevforall.k2go.R.id.fab_feedback);
        switch (org.appdevforall.k2go.feedback.domain.FeedbackButtonRule.action(
                new org.appdevforall.k2go.feedback.data.FeedbackButtonPrefs(activity).isShown(), fab != null)) {
            case ADD:
                add(activity, root, (Placement) placement);
                break;
            case REMOVE:
                ((ViewGroup) fab.getParent()).removeView(fab);
                break;
            default:
                if (fab != null) {
                    setBottomMargin(fab, (Placement) placement);
                }
                break;
        }
    }

    /** K2GO-643: in landscape the navigation bar can be on a side. A parent with side padding clears it already. */
    private static void clearSystemBars(FloatingActionButton fab, Limits limits) {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(fab, (v, insets) -> {
            View parent = (View) v.getParent();
            if (parent == null) {
                return insets;
            }
            androidx.core.graphics.Insets b = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            limits.bars.set(Math.max(0, b.left - parent.getPaddingLeft()), Math.max(0, b.top - parent.getPaddingTop()),
                    Math.max(0, b.right - parent.getPaddingRight()), Math.max(0, b.bottom - parent.getPaddingBottom()));
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            int left = Math.round(limits.edgePx) + limits.bars.left;
            int right = Math.round(limits.edgePx) + limits.bars.right;
            if (lp.leftMargin != left || lp.rightMargin != right) {
                lp.leftMargin = left;
                lp.rightMargin = right;
                v.setLayoutParams(lp);
            }
            applySaved(fab, limits);
            return insets;
        });
        androidx.core.view.ViewCompat.requestApplyInsets(fab);
    }

    /** A screen can install again with a new margin, for example after a rotation. */
    private static void setBottomMargin(View fab, Placement p) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) fab.getLayoutParams();
        int bottom = Math.round(p.bottomMarginDp * fab.getResources().getDisplayMetrics().density);
        if (lp.bottomMargin != bottom) {
            lp.bottomMargin = bottom;
            fab.setLayoutParams(lp);
        }
    }

    private static final class Placement {
        final String screenTag;
        final int bottomMarginDp;
        final int topExclusionDp;
        final int bottomExclusionDp;

        Placement(String screenTag, int bottomMarginDp, int topExclusionDp, int bottomExclusionDp) {
            this.screenTag = screenTag;
            this.bottomMarginDp = bottomMarginDp;
            this.topExclusionDp = topExclusionDp;
            this.bottomExclusionDp = bottomExclusionDp;
        }
    }

    private static void add(android.app.Activity activity, android.view.ViewGroup root, Placement p) {
        float d = activity.getResources().getDisplayMetrics().density;
        FloatingActionButton fab = new FloatingActionButton(activity);
        fab.setId(org.appdevforall.k2go.R.id.fab_feedback);
        fab.setImageResource(org.appdevforall.k2go.R.drawable.ic_feedback_24);
        fab.setContentDescription(activity.getString(org.appdevforall.k2go.R.string.feedback_send));
        // K2GO-269: a compact 40dp disc instead of the 56dp default plus the invisible shadow padding:
        // half an icon of space per side, so the button covers less of a small screen. The 24dp icon
        // keeps its size, and the touch target stays at the 48dp minimum.
        fab.setCustomSize(Math.round(40 * d));
        fab.setMaxImageSize(Math.round(24 * d));
        fab.setEnsureMinTouchTargetSize(true);
        // ADFA-4947: the default FAB background resolved to the same surface as k2go_card_bg
        // (k2go_surface) in both themes, so this floating, draggable button blended into whatever card
        // it hovered over. Tint it with the teal accent + on-teal icon (both flip day/night) so it
        // stays clearly distinct from the cards in either theme (the FAB's default elevation already
        // gives the floating shadow).
        fab.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(activity, org.appdevforall.k2go.R.color.k2go_teal)));
        fab.setImageTintList(android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(activity, org.appdevforall.k2go.R.color.k2go_on_teal)));
        int m = Math.round(16 * d);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM | android.view.Gravity.END);
        lp.setMargins(m, m, m, Math.round(p.bottomMarginDp * d));
        root.addView(fab, lp);
        org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate.markNeedsInternet(fab);
        attach(fab, () -> sendFeedback(activity, p.screenTag), p.topExclusionDp, p.bottomExclusionDp);
    }

    /** ADFA-4538/4932: capture a screenshot, build the diagnostics payload, and hand it off.
     *  ADFA-5130: routing is delegated to {@link FeedbackShareRouter} (email vs share-to-app).
     *  Shared by MainActivity and the redesign. */
    public static void sendFeedback(android.app.Activity activity, String screen) {
        sendFeedback(activity, screen,
                org.appdevforall.k2go.feedback.domain.FeedbackType.GENERAL, null);
    }

    /**
     * ADFA-5119: the same report, typed and with something already written in it.
     *
     * <p>Added for the moment an install gives up. The FAB's version asks the user to explain a
     * screen they are looking at; this one is offered by a failure, where the app knows what
     * happened and the user does not — so the description is filled in from the install log rather
     * than left for someone to guess at. An overload, so the existing call sites are untouched.
     *
     * @param type    what kind of report this is; BUG for a failure the user did not cause
     * @param message a pre-filled description, or null to leave it empty
     */
    public static void sendFeedback(android.app.Activity activity, String screen,
                                    org.appdevforall.k2go.feedback.domain.FeedbackType type,
                                    String message) {
        // K2GO-588: the report leaves through an app the user picks (email, chat), which the app does
        // not control. With Keep offline, say first that this can connect; Keep offline is primary.
        if (!org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(activity)) {
            new org.appdevforall.k2go.ui.dialog.BrandDialog(activity)
                    .setTitle(org.appdevforall.k2go.R.string.k2go_feedback_third_party_title)
                    .setMessage(org.appdevforall.k2go.R.string.k2go_feedback_third_party_msg)
                    .setPositive(org.appdevforall.k2go.R.string.analytics_enroll_decline, () -> { })
                    .setNegative(org.appdevforall.k2go.R.string.k2go_feedback_send_anyway,
                            () -> handOff(activity, screen, type, message))
                    .show();
            return;
        }
        handOff(activity, screen, type, message);
    }

    private static void handOff(android.app.Activity activity, String screen,
                                org.appdevforall.k2go.feedback.domain.FeedbackType type,
                                String message) {
        org.appdevforall.k2go.feedback.data.FeedbackScreenshot.capture(activity, path -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;   // ADFA-4932: activity gone between tap and the async capture callback
            }
            org.appdevforall.k2go.feedback.domain.FeedbackPayload payload =
                    org.appdevforall.k2go.feedback.domain.FeedbackPayload
                            .builder(type)
                            .message(message)
                            .appVersion(org.appdevforall.k2go.feedback.data.FeedbackDiagnostics.appVersionName(activity))
                            .appBuild(org.appdevforall.k2go.feedback.data.FeedbackDiagnostics.appVersionCode(activity))
                            .androidRelease(android.os.Build.VERSION.RELEASE)
                            .device(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
                            .abi(new org.appdevforall.k2go.deviceinfo.domain.GetDeviceArchUseCase(
                                    new org.appdevforall.k2go.deviceinfo.data.BuildDeviceAbiProvider()).execute())
                            .binariesTag(org.appdevforall.k2go.feedback.data.FeedbackDiagnostics.binariesTag(activity))
                            .screen(screen)
                            .screenshot(path)
                            .build();
            // ADFA-5130: route by channel (email keeps the attachment; messaging gets text + the
            // screenshot on the clipboard) instead of always building the single mail chooser, so
            // sharing to Slack/WhatsApp no longer drops the report text. Reporting/analytics move
            // into the router so both channels are handled in one place.
            FeedbackShareRouter.share(activity, payload);
        });
    }
}
