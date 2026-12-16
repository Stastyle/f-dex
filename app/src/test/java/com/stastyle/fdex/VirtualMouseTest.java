package com.stastyle.fdex;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import android.view.MotionEvent;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.Test;

public class VirtualMouseTest {

    @Test
    public void reportMatchesTheDescriptor() {
        assertEquals(VirtualMouse.report7(0, 0, 0, 0, 0).length * 8, inputBits(VirtualMouse.DESCRIPTOR));
    }

    /** The bits of all Input items of a descriptor of short items, per Report Size x Report Count. */
    static int inputBits(byte[] d) {
        int size = 0, count = 0, bits = 0;
        for (int i = 0; i < d.length; ) {
            int prefix = d[i] & 0xFF;
            int n = prefix & 3;
            if (n == 3) n = 4;
            int value = 0;
            for (int k = 0; k < n; k++) value |= (d[i + 1 + k] & 0xFF) << (8 * k);
            switch (prefix & 0xFC) {
                case 0x74: size = value; break;           // Report Size
                case 0x94: count = value; break;          // Report Count
                case 0x80: bits += size * count; break;   // Input
                default: break;
            }
            i += 1 + n;
        }
        return bits;
    }

    @Test
    public void reportPacksLittleEndianAndClamps() {
        assertArrayEquals(new byte[]{0x03, (byte) 0xFE, (byte) 0xFF, 0x05, 0x00, 0x7F, (byte) 0x81},
                VirtualMouse.report7(MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY, -2, 5, 300, -300));
        assertArrayEquals(new byte[]{0x04, (byte) 0xFF, 0x7F, 0x01, (byte) 0x80, 0, 0},
                VirtualMouse.report7(MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_BACK, 70000, -70000, 0, 0));
    }

    @Test
    public void create2HasTheKernelLayout() {
        byte[] e = Uhid.create2(VirtualMouse.NAME, VirtualMouse.PHYS, VirtualMouse.DESCRIPTOR, 0);
        ByteBuffer b = ByteBuffer.wrap(e).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(280, Uhid.CREATE2_HEADER);
        assertEquals(280 + VirtualMouse.DESCRIPTOR.length, e.length);
        assertEquals(11, b.getInt(0));                                   // UHID_CREATE2
        assertEquals(VirtualMouse.NAME, cString(e, 4, 128));
        assertEquals(VirtualMouse.PHYS, cString(e, 132, 64));
        assertEquals("", cString(e, 196, 64));                           // uniq
        assertEquals(VirtualMouse.DESCRIPTOR.length, b.getShort(260));   // rd_size
        assertEquals(3, b.getShort(262));                                // BUS_USB
        assertEquals(0, b.getInt(276));                                  // country
        assertArrayEquals(VirtualMouse.DESCRIPTOR, Arrays.copyOfRange(e, 280, e.length));
    }

    @Test
    public void input2CarriesTheReport() {
        byte[] r = VirtualMouse.report7(1, 0, 0, 0, 0);
        byte[] e = Uhid.input2(r);
        ByteBuffer b = ByteBuffer.wrap(e).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(12, b.getInt(0));                                   // UHID_INPUT2
        assertEquals(r.length, b.getShort(4));
        assertArrayEquals(r, Arrays.copyOfRange(e, 6, e.length));
    }

    @Test
    public void androidDescriptorIsKnownBeforehand() {
        // As Android gave the virtual mouse on the Fold.
        assertEquals("f08476f123f40aaa6cdf88ceda62e00b86b8c7cc", Uhid.androidDescriptor(VirtualMouse.NAME));
    }

    static String cString(byte[] b, int at, int size) {
        int end = at;
        while (end < at + size && b[end] != 0) end++;
        for (int i = end; i < at + size; i++) assertEquals(0, b[i]);
        return new String(b, at, end - at, StandardCharsets.US_ASCII);
    }
}
