/*
 * ============================================================================
 * Name        : NetworkInterfaces.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Shared LAN IP discovery for the Share feature. The java.net half of the single
 *               AP-IP producer (K2GO-471): it gathers interface candidates and the station Wi-Fi
 *               address, then delegates the "which IPv4 is the AP" decision to hotspot/domain/
 *               ApAddress (one tested rule, one place). The ConnectivityManager/LinkProperties half
 *               and the one-producer entry point live in hotspot/data/ApAddressResolver. Uses only
 *               java.net, so it stays reusable/clonable. Share-export, S14 step 3.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import org.appdevforall.k2go.hotspot.domain.ApAddress;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class NetworkInterfaces {

    private NetworkInterfaces() {
    }

    /** Every up/down IPv4 interface flattened to ApAddress candidates (the java.net source). */
    public static List<ApAddress.Candidate> candidates() {
        List<ApAddress.Candidate> out = new ArrayList<>();
        try {
            for (NetworkInterface intf : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                boolean up;
                try { up = intf.isUp(); } catch (Exception e) { up = false; }
                String name = intf.getName();
                for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address)) continue;
                    out.add(new ApAddress.Candidate(name, addr.getHostAddress(), up,
                            addr.isSiteLocalAddress(), addr.isLoopbackAddress()));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /**
     * The IPv4 candidates of ONE interface looked up by name with {@code NetworkInterface.getByName}.
     * K2GO-641: the full {@link #candidates()} enumeration ({@code getNetworkInterfaces}) is blocked
     * for the Wi-Fi Direct group interface on some Android 11+ builds (Samsung One UI: p2p-wlan0-0),
     * but a by-name lookup of that KNOWN interface, whose name the framework handed us, can still read
     * its address. Feeding this through {@link ApAddress#pick} lets the resolver find the real GO IPv4
     * with no guess, so the manager's logged last resort stays a true last resort. Best-effort: any
     * denial or missing interface yields an empty list.
     */
    public static List<ApAddress.Candidate> namedCandidates(String name) {
        List<ApAddress.Candidate> out = new ArrayList<>();
        if (name == null || name.isEmpty()) return out;
        try {
            NetworkInterface intf = NetworkInterface.getByName(name);
            if (intf == null) return out;
            // A formed group interface we were handed is up; if isUp() itself is denied, treat it as up
            // (we only reach here after requestGroupInfo returned a formed group).
            boolean up;
            try { up = intf.isUp(); } catch (Exception e) { up = true; }
            for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                if (!(addr instanceof Inet4Address)) continue;
                out.add(new ApAddress.Candidate(name, addr.getHostAddress(), up,
                        addr.isSiteLocalAddress(), addr.isLoopbackAddress()));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /**
     * The wlan0 IPv4 from a candidate list, or null. Only the fallback of
     * {@code ApAddressResolver.resolveStationWifiIp}, when ConnectivityManager cannot be read: some
     * phones run the LocalOnlyHotspot on wlan0 (K2GO-615).
     */
    public static String stationWifiIp(List<ApAddress.Candidate> cs) {
        if (cs == null) return null;
        for (ApAddress.Candidate c : cs) {
            if ("wlan0".equals(c.ifaceName) && c.up && !c.loopback && c.ipv4 != null) return c.ipv4;
        }
        return null;
    }

    /**
     * True when {@code ip} is assigned to one of this device's own interfaces, including a p2p0 hotspot
     * AP that ConnectivityManager does not expose. A peer at a local address is unreachable: the local
     * route wins and the connection reaches this device (K2GO-376, K2GO-561). False on error.
     */
    public static boolean isLocalAddress(String ip) {
        try {
            InetAddress target = InetAddress.getByName(ip);
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a.equals(target)) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}
