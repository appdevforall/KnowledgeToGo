/*
 * ============================================================================
 * Name        : WebViewPrivacy.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-522, K2GO-581. The system WebView contacts outside servers on its own, from
 *               inside the app process, where the page's own request hooks cannot see it (for
 *               example Google's autofill server). Every in-app page is the box or the local
 *               network, so every host that is not local goes to a closed local port: the WebView
 *               connects to nothing outside the phone and the local network.
 *               https://developer.android.com/reference/androidx/webkit/ProxyConfig.Builder
 * ============================================================================
 */
package org.appdevforall.k2go.util;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import org.appdevforall.k2go.networkpolicy.domain.HostScope;

public final class WebViewPrivacy {

    private WebViewPrivacy() {}

    private static boolean applied;

    /** Once per process, before the first page loads (ResilientWebViewClient). Main thread. */
    public static void apply() {
        if (applied) return;
        applied = true;
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return;   // old WebView
        ProxyConfig.Builder b = new ProxyConfig.Builder()
                .addProxyRule("127.0.0.1:1")   // a local port that refuses at once
                .bypassSimpleHostnames();      // a single-label name is the box or the local network
        for (String r : HostScope.PROXY_BYPASS_RULES) b.addBypassRule(r);
        ProxyController.getInstance().setProxyOverride(b.build(), Runnable::run, () -> { });
    }
}
