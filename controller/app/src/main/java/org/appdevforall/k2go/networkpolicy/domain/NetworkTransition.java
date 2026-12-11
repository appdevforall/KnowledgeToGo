package org.appdevforall.k2go.networkpolicy.domain;

/** Pure rule for the proactive alert: warn when the default network becomes metered. */
public final class NetworkTransition {

    private NetworkTransition() {}

    /**
     * True when the default network is metered and it was not metered before, or
     * when it stays metered but the kind of link changes -- the moment to warn the
     * user that further activity spends data. Any change back to unmetered never
     * warns. A metered-to-metered change warns only when the kind of link changes (for example from mobile data to the
     * hotspot of another phone), so the notice never names the wrong link (K2GO-590).
     *
     * @param previousLink the link of the previous network, or null when it was not metered
     * @param nextLink     the link of the next network, or null when it is not metered
     */
    public static boolean shouldWarn(NetworkClass previous, MeteredLink previousLink,
                                     NetworkClass next, MeteredLink nextLink) {
        if (next != NetworkClass.METERED) return false;
        return previous != NetworkClass.METERED || previousLink != nextLink;
    }
}
