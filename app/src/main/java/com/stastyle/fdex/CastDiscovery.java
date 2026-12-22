package com.stastyle.fdex;

import android.util.Log;

import org.json.JSONException;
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
import java.net.SocketTimeoutException;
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
 * then each hit is asked for its name over the device's local API (8443, or 8008 on older ones).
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
    /** A device known to be there gets longer to answer than one searched for. */
    private static final int ANSWER_TIMEOUT_MS = 1200;
    private static final int THREADS = 64;
    /** Cellular and virtual interfaces: nothing to cast to there. */
    private static final String[] SKIPPED = {"rmnet", "ccmni", "v4-", "dummy", "tun", "ipsec", "lo", "ifb"};

    private CastDiscovery() {}

    /** Hears of each device as soon as it answers, on one of the scan's threads. */
    interface Listener {
        void found(Device d);
    }

    /**
     * Probes all candidate addresses (blocking, a couple of seconds); {@code first} is tried
     * first. Each device also goes to {@code listener}, if any, as it answers.
     */
    static List<Device> scan(String first, Listener listener) {
        Set<String> hosts = new LinkedHashSet<>();
        if (first != null && !first.isEmpty()) hosts.add(first);
        hosts.addAll(candidates());
        Log.i(TAG, "cast scan: " + hosts.size() + " addresses");
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<Device>> probes = new ArrayList<>(hosts.size());
        for (String h : hosts) {
            probes.add(pool.submit(() -> {
                Device d = probe(h);
                if (d != null && listener != null) listener.found(d);
                return d;
            }));
        }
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

    /** Whether {@code host}'s Cast port answers: quick, without asking its name. */
    static boolean answers(String host) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, CastChannel.PORT), ANSWER_TIMEOUT_MS);
            return true;
        } catch (IOException e) {
            return false;
        }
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

    /**
     * The friendly name from {@code /setup/eureka_info}: over HTTPS on 8443, which current
     * firmware serves, else plain HTTP on 8008, which older devices do.
     */
    static String name(String host) {
        String name = name(host, 8443, true);
        return name != null ? name : name(host, 8008, false);
    }

    /**
     * Plain sockets: cleartext HTTP is off for the app, and the device's certificate is
     * self-signed. Only the name is read, and nothing is sent but the request. HTTP/1.1, as a
     * Chromecast closes an HTTP/1.0 request without a word.
     */
    private static String name(String host, int port, boolean tls) {
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress(host, port), 1000);
            raw.setSoTimeout(2000);
            Socket s = tls ? CastChannel.anyCertificate().createSocket(raw, host, port, true) : raw;
            s.getOutputStream().write(("GET /setup/eureka_info?params=name HTTP/1.1\r\nHost: " + host
                    + ":" + port + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String name = nameFrom(new String(readAll(s.getInputStream(), 32 * 1024), StandardCharsets.UTF_8));
            if (name == null) Log.i(TAG, "no name in the reply of " + host + ":" + port);
            return name;
        } catch (Exception e) {
            Log.i(TAG, "no name from " + host + ":" + port + ": " + e);
            return null;
        }
    }

    /** The name in an HTTP reply from {@code eureka_info}, or null if it is not a 200 with one. */
    static String nameFrom(String reply) {
        int body = reply.indexOf("\r\n\r\n");
        if (body < 0 || !reply.matches("(?s)HTTP/1\\.[01] 200\\b.*")) return null;
        try {
            String name = new JSONObject(reply.substring(body + 4)).optString("name", "").trim();
            return name.isEmpty() ? null : name;
        } catch (JSONException e) {
            return null;
        }
    }

    /** Up to {@code max} bytes, until the end; a device that keeps the line open gives what it sent. */
    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        try {
            for (int n; out.size() < max && (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } catch (SocketTimeoutException e) {
            if (out.size() == 0) throw e;
        }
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
