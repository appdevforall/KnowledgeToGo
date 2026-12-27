/*
 * ============================================================================
 * Name        : HelpPathHandler.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. Serves a translated manual page, else the English file of the same path.
 * ============================================================================
 */
package org.appdevforall.k2go.help.data;

import android.content.Context;
import android.webkit.WebResourceResponse;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.webkit.WebViewAssetLoader;

import org.appdevforall.k2go.help.domain.HelpLanguage;

import java.io.File;
import java.io.IOException;

/**
 * The WebView handler of {@code /help/<lang>/<path>} (K2GO-689). The file comes from the extracted
 * translation ({@link BundledHelpManuals}) when it has that path, else from the English manual in
 * {@code assets/help/}. So the translated pages use the one English skin (css, js, images), and a
 * page with no translation opens in English.
 */
public final class HelpPathHandler implements WebViewAssetLoader.PathHandler {

    private final Context app;
    private final WebViewAssetLoader.AssetsPathHandler assets;

    public HelpPathHandler(Context context) {
        this.app = context.getApplicationContext();
        this.assets = new WebViewAssetLoader.AssetsPathHandler(app);
    }

    @Nullable
    @Override
    public WebResourceResponse handle(@NonNull String path) {
        int slash = path.indexOf('/');
        if (slash <= 0 || slash == path.length() - 1) {
            return null;
        }
        String language = path.substring(0, slash);
        String rel = path.substring(slash + 1);
        // The path comes decoded from the URL: only a language tag names a folder (no "..").
        if (!HelpLanguage.isManualName(language)) {
            return null;
        }
        File langDir = new File(BundledHelpManuals.rootDir(app), language);
        if (isInside(new File(langDir, rel), langDir) && new File(langDir, rel).isFile()) {
            WebResourceResponse r =
                    new WebViewAssetLoader.InternalStoragePathHandler(app, langDir).handle(rel);
            if (r != null && r.getData() != null) {
                return r;
            }
        }
        return assets.handle("help/" + rel);
    }

    private static boolean isInside(File file, File dir) {
        try {
            String d = dir.getCanonicalPath() + File.separator;
            return file.getCanonicalPath().startsWith(d);
        } catch (IOException e) {
            return false;
        }
    }
}
