/*
 * ============================================================================
 * Name        : LicenseRepository.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Port: reads the license catalog that the build wrote into the APK.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

public interface LicenseRepository {

    /** Reads the catalog. Blocking: call it off the main thread. */
    LicenseCatalog load() throws LicenseException;

    /** The version of a native program in the APK (file name, for example "libproot.so"), or "". */
    String nativeVersion(String fileName);
}
