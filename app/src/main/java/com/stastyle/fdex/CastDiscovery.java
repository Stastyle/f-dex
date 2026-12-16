package com.stastyle.fdex;

import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Finds Cast devices without multicast: every IPv4 /24 the phone is on (the hotspot's own
 * subnet included, which Android's Cast discovery ignores) is probed for the Cast port 8009,
 * then each hit is asked for its name over the device's local HTTP API on port 8008.
 */
final class CastDiscovery {

    static final class Device {
        final String host;
        final String name;

        Device(String host, String name) {
            this.host = host;
            this.name = name == null || name.isEmpty() ? host : name;
        }

        @Override
        public String toString() {
            return name.equals(host) ? host : name + " (" + host + ")";
        }
    }

    private static final String TAG = FdexDisplayService.TAG;
    private static final int CONNECT_TIMEOUT_MS = 400;
    private static final int THREADS = 64;
    /** Cellular and virtual interfaces: nothing to cast to there. */
    private static final String[] SKIPPED = {"rmnet", "ccmni", "v4-", "dummy", "tun", "ipsec", "lo", "ifb"};

    private CastDiscovery() {}

    /** Probes all candidate addresses (blocking, a couple of seconds); {@code first} is tried first. */
    static List<Device> scan(String first) {
        Set<String> hosts = new LinkedHashSet<>();
        if (first != null && !first.isEmpty()) hosts.add(first);
        hosts.addAll(candidates());
        Log.i(TAG, "cast scan: " + hosts.size() + " addresses");
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<Device>> probes = new ArrayList<>(hosts.size());
        for (String h : hosts) probes.add(pool.submit(() -> probe(h)));
        List<Device> found = new ArrayList<>();
        for (Future<Device> f : probes) {
            try {
                Device d = f.get(10, TimeUnit.SECONDS);
                if (d != null) found.add(d);
            } catch (Exception ignored) {
            }
        }
        pool.shutdownNow();
        Log.i(TAG, "cast scan found " + found);
        return found;
    }

    /** A device at {@code host} if its Cast port answers, else null. */
    static Device probe(String host) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, CastChannel.PORT), CONNECT_TIMEOUT_MS);
        } catch (IOException e) {
            return null;
        }
        return new Device(host, name(host));
    }

    /** The friendly name from {@code /setup/eureka_info}; plain socket because cleartext HTTP is off. */
    static String name(String host) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, 8008), 1000);
            s.setSoTimeout(2000);
            s.getOutputStream().write(("GET /setup/eureka_info?params=name HTTP/1.0\r\nHost: " + host
                    + ":8008\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String reply = new String(readAll(s.getInputStream(), 32 * 1024), StandardCharsets.UTF_8);
            int body = reply.indexOf("\r\n\r\n");
            if (body < 0) return null;
            return new JSONObject(reply.substring(body + 4)).optString("name", null);
        } catch (Exception e) {
            Log.i(TAG, "no name from " + host + ": " + e);
            return null;
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while (out.size() < max && (n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** Every other address of the /24 around each local private IPv4 address. */
    static List<String> candidates() {
        List<String> hosts = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || skipped(ni.getName())) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    byte[] ip = a.getAddress();
                    Log.i(TAG, "cast scan on " + ni.getName() + " " + a.getHostAddress());
                    String prefix = (ip[0] & 0xFF) + "." + (ip[1] & 0xFF) + "." + (ip[2] & 0xFF) + ".";
                    for (int i = 1; i < 255; i++) {
                        if (i != (ip[3] & 0xFF)) hosts.add(prefix + i);
                    }
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "interfaces: " + e);
        }
        return hosts;
    }

    static boolean skipped(String name) {
        for (String p : SKIPPED) {
            if (name.startsWith(p)) return true;
        }
        return false;
    }
}
