/*
 * ============================================================================
 * Name        : ApAddressResolver.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-471. The ONE producer of the AP IPv4. Gathers candidates from the framework-
 *               authoritative source (ConnectivityManager + LinkProperties, which is NOT subject to
 *               the raw java.net interface-enumeration limits of Android 11+) AND from the java.net
 *               scan, then hands all of them to the single ApAddress decision. Both the Wi-Fi Direct
 *               path and the LocalOnlyHotspot path call this, so there is one producer, not two.
 *               Returns null when the address is not up yet: the caller polls and, on exhaustion,
 *               publishes the unresolved terminal. It never falls back to a 192.168.49.1 guess.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.data;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.appdevforall.k2go.hotspot.domain.ApAddress;
import org.appdevforall.k2go.hotspot.domain.StationWifi;
import org.appdevforall.k2go.sync.transport.NetworkInterfaces;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

public final class ApAddressResolver {

    private ApAddressResolver() {}

    /**
     * Resolve the AP IPv4 once, or null if it is not up yet. [ifaceHint] is the interface the AP
     * mechanism named (the Wi-Fi Direct group interface), or null for LocalOnlyHotspot.
     */
    public static String resolveOnce(Context ctx, String ifaceHint) {
        List<ApAddress.Candidate> candidates = new ArrayList<>(NetworkInterfaces.candidates());  // one scan
        String wifiIp = stationWifiIp(ctx, candidates);              // excluded so we never serve the join net
        candidates.addAll(linkPropertyCandidates(ctx));              // framework-authoritative source
        candidates.addAll(NetworkInterfaces.namedCandidates(ifaceHint));  // K2GO-641: by-name read of the group iface
        return ApAddress.pick(candidates, ifaceHint, wifiIp);
    }

    /**
     * This device's station Wi-Fi IPv4 (the Wi-Fi it is a client on), or null when it is not on Wi-Fi.
     * K2GO-376: the Share address selector offers this as the alternative to the hotspot AP IP, so two
     * peers already on the same Wi-Fi pull over it instead of the finicky Wi-Fi Direct link. Same
     * producer as resolveOnce (one interface scan plus the framework source), so both addresses agree.
     * K2GO-615: the one source of this address for Connect, Clone and Share.
     */
    public static String resolveStationWifiIp(Context ctx) {
        return stationWifiIp(ctx, null);
    }

    /**
     * The IPv4 of the Wi-Fi network this phone is a client on, as ConnectivityManager reports it
     * (rule: StationWifi), or null when it is on no Wi-Fi network. K2GO-615: not the wlan0 name,
     * because some phones run the LocalOnlyHotspot on wlan0 (LG K8, Android 8.1). Uses the name rule
     * when the framework cannot be read, or when a Wi-Fi network is up but has no IPv4 there yet
     * (java.net can see the DHCP address first).
     */
    private static String stationWifiIp(Context ctx, List<ApAddress.Candidate> scanned) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            Network[] nets = (cm == null) ? null : cm.getAllNetworks();
            if (nets != null) {
                List<StationWifi.Net> flat = new ArrayList<>();
                for (Network n : nets) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc == null) continue;
                    LinkProperties lp = cm.getLinkProperties(n);
                    flat.add(new StationWifi.Net(
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                            nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                            firstIpv4(lp)));
                }
                StationWifi.Result r = StationWifi.pick(flat);
                if (!r.onWifi) return null;
                if (r.ipv4 != null) return r.ipv4;
            }
        } catch (Exception ignored) {
            // A locked-down build may deny this: use the name rule below.
        }
        return NetworkInterfaces.stationWifiIp(scanned != null ? scanned : NetworkInterfaces.candidates());
    }

    private static String firstIpv4(LinkProperties lp) {
        if (lp == null) return null;
        for (LinkAddress la : lp.getLinkAddresses()) {
            InetAddress a = la.getAddress();
            if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
        }
        return null;
    }

    /** ConnectivityManager/LinkProperties candidates. Best-effort: any failure yields an empty list. */
    private static List<ApAddress.Candidate> linkPropertyCandidates(Context ctx) {
        List<ApAddress.Candidate> out = new ArrayList<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return out;
            Network[] nets = cm.getAllNetworks();
            if (nets == null) return out;
            for (Network n : nets) {
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                String iface = lp.getInterfaceName();
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    out.add(new ApAddress.Candidate(iface, a.getHostAddress(), true,
                            a.isSiteLocalAddress(), false));
                }
            }
        } catch (Exception ignored) {
            // A locked-down build may deny this: fall back to the java.net candidates already gathered.
        }
        return out;
    }
}
