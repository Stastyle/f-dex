package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CastDiscoveryTest {

    private static String reply(String status, String body) {
        return status + "\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n" + body;
    }

    @Test
    public void nameFromEurekaInfo() {
        assertEquals("Living Room TV", CastDiscovery.nameFrom(reply("HTTP/1.1 200 OK", "{\"name\":\"Living Room TV\"}")));
        assertEquals("סלון", CastDiscovery.nameFrom(reply("HTTP/1.0 200 OK", "{\"name\":\" סלון \",\"version\":12}")));
    }

    /** What a Chromecast with Google TV (cast build 1.56) sends: headers without a space, more fields. */
    @Test
    public void nameFromARealChromecast() {
        String reply = "HTTP/1.1 200 OK\r\nAccess-Control-Allow-Headers:Content-Type\r\nCache-Control:no-cache\r\n"
                + "Content-Length:83\r\nContent-Type:application/json\r\n\r\n"
                + "{\"bssid\":\"32:93:f0:35:00:00\",\"build_version\":\"467165\",\"name\":\"Man Cave TV\",\"ssid\":\"x\"}";
        assertEquals("Man Cave TV", CastDiscovery.nameFrom(reply));
    }

    @Test
    public void okWithoutReasonPhrase() {
        assertEquals("TV", CastDiscovery.nameFrom(reply("HTTP/1.1 200", "{\"name\":\"TV\"}")));
    }

    @Test
    public void noNameOnErrors() {
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 403 Forbidden", "{\"name\":\"TV\"}")));
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 404 Not Found", "")));
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 2000 OK", "{\"name\":\"TV\"}")));
    }

    @Test
    public void noNameInOddReplies() {
        assertNull(CastDiscovery.nameFrom(""));
        assertNull(CastDiscovery.nameFrom("HTTP/1.1 200 OK\r\n"));
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 200 OK", "not json")));
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 200 OK", "{\"version\":12}")));
        assertNull(CastDiscovery.nameFrom(reply("HTTP/1.1 200 OK", "{\"name\":\"  \"}")));
    }
}
