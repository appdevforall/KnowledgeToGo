/*
 * ============================================================================
 * Name        : LicenseException.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. The license catalog in the APK cannot be read.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

public class LicenseException extends Exception {

    public LicenseException(String message, Throwable cause) {
        super(message, cause);
    }
}
