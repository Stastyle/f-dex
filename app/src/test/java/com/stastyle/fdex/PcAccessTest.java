package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;

public class PcAccessTest {

    private static InetAddress ip(String s) throws UnknownHostException {
        return InetAddress.getByName(s);
    }

    private static PcAccess.Local local(String name, String address, int prefix) throws UnknownHostException {
        return new PcAccess.Local(name, ip(address), prefix);
    }

    private static InetAddress mapped(int a, int b, int c, int d) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF,
                (byte) a, (byte) b, (byte) c, (byte) d});
    }

    @Test
    public void localNetworkInterfacesOnly() {
        assertTrue(PcAccess.lanInterface("wlan0"));
        assertTrue(PcAccess.lanInterface("swlan0"));
        assertTrue(PcAccess.lanInterface("ap0"));
        assertTrue(PcAccess.lanInterface("rndis0"));
        assertTrue(PcAccess.lanInterface("eth0"));
        assertFalse(PcAccess.lanInterface("rmnet_data0"));
        assertFalse(PcAccess.lanInterface("ccmni1"));
        assertFalse(PcAccess.lanInterface("tun0"));
        assertFalse(PcAccess.lanInterface("lo"));
        assertFalse(PcAccess.lanInterface("dummy0"));
        assertFalse(PcAccess.lanInterface(null));
    }

    @Test
    public void wifiComesFirst() {
        assertTrue(PcAccess.rank("wlan0") < PcAccess.rank("swlan0"));
        assertTrue(PcAccess.rank("swlan0") < PcAccess.rank("rndis0"));
    }

    @Test
    public void privateRanges() throws UnknownHostException {
        for (String a : new String[]{"10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.0.10", "169.254.3.4",
                "fd12::1", "fe80::1"}) {
            assertTrue(a, PcAccess.privateAddress(ip(a)));
        }
        for (String a : new String[]{"8.8.8.8", "172.32.0.1", "172.15.0.1", "100.64.0.1", "192.169.0.1",
                "2001:db8::1"}) {
            assertFalse(a, PcAccess.privateAddress(ip(a)));
        }
        assertTrue(PcAccess.privateAddress(mapped(192, 168, 1, 5)));
        assertFalse(PcAccess.privateAddress(mapped(8, 8, 8, 8)));
    }

    @Test
    public void sameSubnetByPrefix() throws UnknownHostException {
        assertTrue(PcAccess.sameSubnet(ip("192.168.1.20"), ip("192.168.1.7"), 24));
        assertFalse(PcAccess.sameSubnet(ip("192.168.1.20"), ip("192.168.2.7"), 24));
        assertTrue(PcAccess.sameSubnet(ip("192.168.1.20"), ip("192.168.2.7"), 16));
        assertFalse(PcAccess.sameSubnet(ip("192.168.1.20"), ip("fe80::1"), 24));
    }

    @Test
    public void allowsAComputerOnTheSameWifiOrHotspot() throws UnknownHostException {
        assertTrue(PcAccess.allowed(local("wlan0", "192.168.50.31", 24), ip("192.168.50.95")));
        assertTrue(PcAccess.allowed(local("swlan0", "10.135.71.1", 24), ip("10.135.71.200")));
        assertTrue(PcAccess.allowed(local("wlan0", "192.168.50.31", 24), mapped(192, 168, 50, 95)));
    }

    @Test
    public void refusesEverythingElse() throws UnknownHostException {
        // Another subnet, the mobile network, a VPN, the phone itself, public and too-wide networks.
        assertFalse(PcAccess.allowed(local("wlan0", "192.168.50.31", 24), ip("192.168.51.95")));
        assertFalse(PcAccess.allowed(local("rmnet_data2", "10.20.30.40", 8), ip("10.20.30.41")));
        assertFalse(PcAccess.allowed(local("tun0", "10.8.0.2", 24), ip("10.8.0.1")));
        assertFalse(PcAccess.allowed(local("wlan0", "192.168.50.31", 24), ip("127.0.0.1")));
        assertFalse(PcAccess.allowed(local("wlan0", "192.168.50.31", 0), ip("8.8.8.8")));
        assertFalse(PcAccess.allowed(local("wlan0", "192.168.50.31", 0), ip("10.0.0.1")));
        assertFalse(PcAccess.allowed(null, ip("192.168.50.95")));
    }

    @Test
    public void mappedAddressesBecomePlain() throws UnknownHostException {
        assertEquals(ip("10.0.0.1"), PcAccess.plain(mapped(10, 0, 0, 1)));
    }
}
