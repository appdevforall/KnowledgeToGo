package org.appdevforall.k2go.feedback.presentation;

import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import org.appdevforall.k2go.BuildConfig;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.deviceinfo.data.BuildDeviceAbiProvider;
import org.appdevforall.k2go.deviceinfo.domain.GetDeviceArchUseCase;
import org.appdevforall.k2go.feedback.data.FeedbackButtonPrefs;
import org.appdevforall.k2go.feedback.data.FeedbackTransport;
import org.appdevforall.k2go.feedback.data.FeedbackDiagnostics;
import org.appdevforall.k2go.feedback.data.MailtoFeedbackTransport;
import org.appdevforall.k2go.feedback.domain.FeedbackButtonSettings;
import org.appdevforall.k2go.feedback.domain.FeedbackPayload;
import org.appdevforall.k2go.feedback.domain.FeedbackType;
import org.appdevforall.k2go.redesign.SettingsUi;

/**
 * "Send feedback" form (operator v1): category + message. Builds a {@link FeedbackPayload} and
 * hands it to the user's mail app. The form asks for no contact data: the user's own mail app
 * supplies the reply address (K2GO-504, Play Data safety).
 */
public class FeedbackFragment extends Fragment {

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_feedback, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(v, savedInstanceState);
        org.appdevforall.k2go.help.TooltipWiring.wireAll(v);

        // K2GO-486: the user's choice to show the feedback button; FeedbackFab is its one reader.
        FeedbackButtonSettings button = new FeedbackButtonPrefs(requireContext());
        LinearLayout moreBox = v.findViewById(R.id.feedback_button_box);
        SettingsUi.toggle(requireContext(), moreBox,
                getString(R.string.k2go_feedback_show_button), button.isShown(), shown -> {
                    button.setShown(shown);
                    FeedbackFab.refresh(requireActivity());
                });
        // Folded by default; open when the button is hidden, so the way back is in view.
        MaterialButton more = v.findViewById(R.id.feedback_more);
        showMore(more, moreBox, !button.isShown());
        more.setOnClickListener(x -> toggleMore(more, moreBox, moreBox.getVisibility() != View.VISIBLE));
        // TalkBack says "expanded" or "collapsed" from these standard actions, in the user's language.
        ViewCompat.setAccessibilityDelegate(more, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(moreBox.getVisibility() == View.VISIBLE
                        ? AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_COLLAPSE
                        : AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_EXPAND);
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfoCompat.ACTION_EXPAND
                        || action == AccessibilityNodeInfoCompat.ACTION_COLLAPSE) {
                    toggleMore(more, moreBox, action == AccessibilityNodeInfoCompat.ACTION_EXPAND);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });

        Spinner category = v.findViewById(R.id.feedback_category);
        EditText message = v.findViewById(R.id.feedback_message);
        Button send = v.findViewById(R.id.feedback_send);

        // K2GO-588: with Keep offline, this screen sends nothing. The buttons look grey but stay
        // tappable, so a tap can say why and where to change it.
        final boolean keptOffline =
                !org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(requireContext());
        if (keptOffline) {
            send.setAlpha(0.5f);
        }

        Button forceCrash = v.findViewById(R.id.feedback_force_crash);
        if (BuildConfig.DEBUG) {
            forceCrash.setVisibility(View.VISIBLE);
            if (keptOffline) forceCrash.setAlpha(0.5f);
            forceCrash.setOnClickListener(x -> {
                if (keptOffline) {
                    explainKeptOffline(x);
                    return;
                }
                throw new RuntimeException("K2Go test crash");
            });
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, new String[]{
                getString(R.string.feedback_cat_bug),
                getString(R.string.feedback_cat_suggestion),
                getString(R.string.feedback_cat_content)});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        category.setAdapter(adapter);

        send.setOnClickListener(view -> {
            if (keptOffline) {
                explainKeptOffline(view);
                return;
            }
            String msg = message.getText().toString().trim();
            if (msg.isEmpty()) {
                Toast.makeText(requireContext(), R.string.feedback_empty_message, Toast.LENGTH_SHORT).show();
                return;
            }
            FeedbackPayload payload = FeedbackPayload.builder(typeFor(category.getSelectedItemPosition()))
                    .message(msg)
                    .appVersion(FeedbackDiagnostics.appVersionName(requireContext()))
                    .appBuild(FeedbackDiagnostics.appVersionCode(requireContext()))
                    .androidRelease(Build.VERSION.RELEASE)
                    .device(Build.MANUFACTURER + " " + Build.MODEL)
                    .abi(new GetDeviceArchUseCase(new BuildDeviceAbiProvider()).execute())
                    .binariesTag(FeedbackDiagnostics.binariesTag(requireContext()))
                    .build();
            FeedbackTransport transport = new MailtoFeedbackTransport();
            boolean ok = transport.send(requireContext(), payload);
            if (ok) {
                // ADFA-4466 Phase 2: feedback-channel adoption (no content; no-op unless opted in).
                org.appdevforall.k2go.analytics.AnalyticsClient.with(requireContext()).logFeedbackSent();
            } else {
                Toast.makeText(requireContext(), R.string.feedback_no_email_app, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void showMore(MaterialButton more, View box, boolean open) {
        box.setVisibility(open ? View.VISIBLE : View.GONE);
        more.setIconResource(open ? R.drawable.ic_expand_less : R.drawable.ic_expand_more);
    }

    /** A change by the user: TalkBack reads the new state at once. */
    private static void toggleMore(MaterialButton more, View box, boolean open) {
        showMore(more, box, open);
        more.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    private void explainKeptOffline(View anchor) {
        org.appdevforall.k2go.util.Snackbars.make(anchor, getString(R.string.k2go_feedback_kept_offline,
                getString(org.appdevforall.k2go.delivery.presentation.OnlineChoiceDialog.choiceLabel()))).show();
    }

    private static FeedbackType typeFor(int position) {
        switch (position) {
            case 1:
                return FeedbackType.SUGGESTION;
            case 2:
                return FeedbackType.CONTENT_REQUEST;
            default:
                return FeedbackType.BUG;
        }
    }
}
