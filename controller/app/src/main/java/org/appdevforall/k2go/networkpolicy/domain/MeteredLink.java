package org.appdevforall.k2go.networkpolicy.domain;

/**
 * The kind of link of a metered default network. It only chooses the words of the metered notice
 * (K2GO-590). The cost rule stays {@link NetworkClass} (NOT_METERED, ADR-395): a transport never
 * decides if a network costs data.
 *
 * <p>A metered Wi-Fi is usually the hotspot of another phone (Android marks it from the hotspot
 * DHCP hint), or a Wi-Fi that the user marked as metered. An app cannot tell these two apart.
 */
public enum MeteredLink {

    /** The phone's own cellular data. */
    MOBILE_DATA,

    /** A Wi-Fi network that Android or the user marked as metered. */
    WIFI,

    /** Any other link (for example ethernet or a VPN with no known transport). */
    OTHER;

    /**
     * Pure mapping from the transports of the active default network. Cellular comes first: a VPN
     * over cellular data reports the cellular transport too.
     *
     * @param cellular the default network has TRANSPORT_CELLULAR
     * @param wifi     the default network has TRANSPORT_WIFI
     */
    public static MeteredLink from(boolean cellular, boolean wifi) {
        if (cellular) return MOBILE_DATA;
        if (wifi) return WIFI;
        return OTHER;
    }
}
