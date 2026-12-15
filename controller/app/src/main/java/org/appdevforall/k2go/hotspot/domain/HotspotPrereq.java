/*
 * ============================================================================
 * Name        : HotspotPrereq.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. A system toggle the hotspot needs that has no runtime prompt. The
 *               checklist (ADR-K2GO-641) shows one row per unmet value. The runtime permission
 *               (FINE on API 32 and below, NEARBY on 33+) is NOT here: it has a native prompt,
 *               requested by HotspotPermissions.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

/** A precondition that only Settings can satisfy (no runtime permission dialog covers it). */
public enum HotspotPrereq {
    /** The Wi-Fi radio is on. The Wi-Fi Direct fixed-credential hotspot needs it. */
    WIFI,
    /** Location services (the master toggle) are on. startLocalOnlyHotspot needs it on API 32 and below. */
    LOCATION
}
