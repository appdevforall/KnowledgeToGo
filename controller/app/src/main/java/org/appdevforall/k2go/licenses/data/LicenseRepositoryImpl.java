/*
 * ============================================================================
 * Name        : LicenseRepositoryImpl.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Reads the license catalog and the native program versions from the APK.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.data;

import android.content.Context;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.arch.data.AbiSource;
import org.appdevforall.k2go.licenses.domain.LicenseCatalog;
import org.appdevforall.k2go.licenses.domain.LicenseException;
import org.appdevforall.k2go.licenses.domain.LicenseRepository;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

public final class LicenseRepositoryImpl implements LicenseRepository {

    private static final String MANIFEST = "ninja_manifest.json";

    private final Context appContext;
    private Map<String, String> nativeVersions;

    public LicenseRepositoryImpl(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Override
    public LicenseCatalog load() throws LicenseException {
        try (InputStream in = appContext.getResources().openRawResource(R.raw.aboutlibraries)) {
            return LicenseJson.catalog(read(in));
        } catch (IOException | JSONException | RuntimeException e) {
            throw new LicenseException("cannot read the license catalog", e);
        }
    }

    @Override
    public synchronized String nativeVersion(String fileName) {
        if (nativeVersions == null) nativeVersions = readNativeVersions();
        String v = nativeVersions.get(fileName);
        return v == null ? "" : v;
    }

    /** A missing or bad manifest only hides the versions; the licenses still show. */
    private Map<String, String> readNativeVersions() {
        try (InputStream in = appContext.getAssets().open(MANIFEST)) {
            return LicenseJson.nativeVersions(read(in), AbiSource.appAbi());
        } catch (IOException | JSONException | RuntimeException e) {
            return Collections.emptyMap();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
