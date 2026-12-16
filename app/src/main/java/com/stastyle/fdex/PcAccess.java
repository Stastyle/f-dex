package com.stastyle.fdex;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Which computers may reach DeX on a computer: only ones on the phone's own local network (its
 * Wi-Fi, its hotspot, a USB or Ethernet link), from a private address in the same subnet, never
 * through the mobile network or a VPN. The rules are pure, so they are unit-tested.
 */
final class PcAccess {

    /** Interfaces of a local network, by name: Wi-Fi, the hotspot, Wi-Fi Direct, USB, Ethernet. */
    private static final String[] LAN = {"wlan", "swlan", "ap", "softap", "p2p", "eth", "rndis", "usb", "ncm", "bt-pan"};

    private PcAccess() {
    }

    /** One of the phone's local-network addresses. */
    record Local(String interfaceName, InetAddress address, int prefix) {}

    static boolean lanInterface(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        for (String p : LAN) {
            if (n.startsWith(p)) return true;
        }
        return false;
    }

    /** Wi-Fi first (the usual case), then the hotspot, then the rest. */
    static int rank(String interfaceName) {
        String n = interfaceName.toLowerCase(Locale.ROOT);
        if (n.startsWith("wlan")) return 0;
        if (n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap")) return 1;
        return 2;
    }

    /** An IPv4 address an IPv6 socket shows as ::ffff:a.b.c.d, as itself. */
    static InetAddress plain(InetAddress a) {
        if (a instanceof Inet6Address) {
            byte[] b = a.getAddress();
            boolean mapped = b[10] == (byte) 0xFF && b[11] == (byte) 0xFF;
            for (int i = 0; i < 10 && mapped; i++) mapped = b[i] == 0;
            if (mapped) {
                try {
                    return InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]});
                } catch (UnknownHostException e) {
                    return a;
                }
            }
        }
        return a;
    }

    /** True for the private and link-local ranges (RFC 1918, RFC 3927, RFC 4193, RFC 4291). */
    static boolean privateAddress(InetAddress address) {
        InetAddress a = plain(address);
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int o0 = b[0] & 0xFF, o1 = b[1] & 0xFF;
            return o0 == 10 || (o0 == 172 && o1 >= 16 && o1 <= 31) || (o0 == 192 && o1 == 168)
                    || (o0 == 169 && o1 == 254);
        }
        int o0 = b[0] & 0xFF, o1 = b[1] & 0xFF;
        return (o0 & 0xFE) == 0xFC || (o0 == 0xFE && (o1 & 0xC0) == 0x80);
    }

    /** True if both addresses are in the same /{@code prefix} network. */
    static boolean sameSubnet(InetAddress a, InetAddress b, int prefix) {
        byte[] x = plain(a).getAddress(), y = plain(b).getAddress();
        if (x.length != y.length || prefix < 0 || prefix > x.length * 8) return false;
        for (int bit = 0; bit < prefix; bit++) {
            int mask = 0x80 >> (bit & 7);
            if ((x[bit >> 3] & mask) != (y[bit >> 3] & mask)) return false;
        }
        return true;
    }

    /**
     * True if a computer at {@code remote} that reached the phone at {@code local} may talk to
     * DeX: the phone's side is a local-network interface, and the computer's address is a private
     * one in the same subnet as it.
     */
    static boolean allowed(Local local, InetAddress remote) {
        if (local == null || remote == null || !lanInterface(local.interfaceName())) return false;
        InetAddress r = plain(remote);
        if (r.isLoopbackAddress() || r.isAnyLocalAddress() || r.isMulticastAddress()) return false;
        // A /0 or /1 "subnet" would let anything in; a local network is never that wide.
        int prefix = Math.max(local.prefix(), r instanceof Inet4Address ? 8 : 10);
        return privateAddress(r) && privateAddress(local.address()) && sameSubnet(local.address(), r, prefix);
    }

    /** The phone's local-network address {@code local} belongs to; null if it is not one. */
    static Local local(InetAddress local) {
        InetAddress l = plain(local);
        try {
            NetworkInterface ni = NetworkInterface.getByInetAddress(l);
            if (ni == null || !ni.isUp()) return null;
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (ia.getAddress().equals(l)) return new Local(ni.getName(), l, ia.getNetworkPrefixLength());
            }
        } catch (SocketException e) {
            return null;
        }
        return null;
    }

    /** The phone's IPv4 addresses on local networks, the one to show first. */
    static List<Local> addresses() {
        List<Local> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || !lanInterface(ni.getName())) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (a instanceof Inet4Address && privateAddress(a)) {
                        out.add(new Local(ni.getName(), a, ia.getNetworkPrefixLength()));
                    }
                }
            }
        } catch (SocketException | NullPointerException e) {
            return out;
        }
        out.sort(Comparator.comparingInt(l -> rank(l.interfaceName())));
        return out;
    }
}
