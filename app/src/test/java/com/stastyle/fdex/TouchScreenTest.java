package com.stastyle.fdex;

import static com.stastyle.fdex.TouchScreen.ABS_MT_POSITION_X;
import static com.stastyle.fdex.TouchScreen.ABS_MT_POSITION_Y;
import static com.stastyle.fdex.TouchScreen.ABS_MT_SLOT;
import static com.stastyle.fdex.TouchScreen.ABS_MT_TRACKING_ID;
import static com.stastyle.fdex.TouchScreen.EV_ABS;
import static com.stastyle.fdex.TouchScreen.EV_SYN;
import static com.stastyle.fdex.TouchScreen.SYN_DROPPED;
import static com.stastyle.fdex.TouchScreen.SYN_REPORT;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.List;

import org.junit.Test;

public class TouchScreenTest {

    /** Trimmed from a Galaxy Z Fold's {@code getevent -pl}. */
    private static final String GETEVENT =
            "add device 1: /dev/input/event12\n"
            + "  bus:      0000\n"
            + "  name:     \"sec_touchscreen2\"\n"
            + "  events:\n"
            + "    KEY (0001): KEY_WAKEUP            BTN_TOOL_FINGER       BTN_TOUCH\n"
            + "    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_TOUCH_MAJOR    : value 0, min 0, max 255, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_X     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_Y     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_TRACKING_ID    : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n"
            + "  input props:\n"
            + "    INPUT_PROP_DIRECT\n"
            + "add device 2: /dev/input/event10\n"
            + "  name:     \"sec_touchpad\"\n"
            + "  events:\n"
            + "    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_X     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_Y     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "  input props:\n"
            + "    INPUT_PROP_POINTER\n"
            + "add device 3: /dev/input/event11\n"
            + "  name:     \"sec_touchproximity\"\n"
            + "  events:\n"
            + "    ABS (0003): ABS_MT_CUSTOM         : value 0, min 0, max 255, fuzz 0, flat 0, resolution 0\n"
            + "  input props:\n"
            + "    INPUT_PROP_DIRECT\n"
            + "add device 4: /dev/input/event3\n"
            + "  name:     \"gpio_keys\"\n"
            + "  events:\n"
            + "    KEY (0001): KEY_VOLUMEDOWN        KEY_POWER\n"
            + "  input props:\n"
            + "    <none>\n"
            + "add device 5: /dev/input/event9\n"
            + "  name:     \"sec_touchscreen\"\n"
            + "  events:\n"
            + "    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_X     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_POSITION_Y     : value 0, min 0, max 4095, fuzz 0, flat 0, resolution 0\n"
            + "                ABS_MT_TRACKING_ID    : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0\n"
            + "  input props:\n"
            + "    INPUT_PROP_DIRECT\n";

    @Test
    public void panelsAreTheTouchscreensOnly() {
        List<TouchScreen.Panel> panels = TouchScreen.panels(GETEVENT);
        assertEquals(2, panels.size());
        TouchScreen.Panel cover = panels.get(0);
        assertEquals("/dev/input/event12", cover.path);
        assertEquals("sec_touchscreen2", cover.name);
        assertEquals(0, cover.minX);
        assertEquals(4095, cover.maxX);
        assertEquals(0, cover.minY);
        assertEquals(4095, cover.maxY);
        assertEquals(10, cover.slots);
        assertEquals("/dev/input/event9", panels.get(1).path);  // the last device counts too
    }

    @Test
    public void noPanels() {
        assertEquals(0, TouchScreen.panels("").size());
    }

    private static TouchScreen.Slots slots() {
        return new TouchScreen.Slots(new TouchScreen.Panel("p", "n", 0, 4095, 0, 4095, 10));
    }

    private static float[] frame(TouchScreen.Slots s, int... abs) {
        for (int i = 0; i < abs.length; i += 2) assertNull(s.event(EV_ABS, abs[i], abs[i + 1]));
        return s.event(EV_SYN, SYN_REPORT, 0);
    }

    @Test
    public void oneFinger() {
        TouchScreen.Slots s = slots();
        assertArrayEquals(new float[]{0.25f, 0.5f},
                frame(s, ABS_MT_SLOT, 0, ABS_MT_TRACKING_ID, 7, ABS_MT_POSITION_X, 1024, ABS_MT_POSITION_Y, 2048), 0f);
        assertArrayEquals(new float[]{0.5f, 0.5f}, frame(s, ABS_MT_POSITION_X, 2048), 0f);
        assertNull("nothing changed", frame(s));
        assertArrayEquals(new float[0], frame(s, ABS_MT_TRACKING_ID, -1), 0f);
    }

    @Test
    public void twoFingers() {
        TouchScreen.Slots s = slots();
        frame(s, ABS_MT_SLOT, 0, ABS_MT_TRACKING_ID, 1, ABS_MT_POSITION_X, 0, ABS_MT_POSITION_Y, 0);
        assertArrayEquals(new float[]{0f, 0f, 0.5f, 0.25f},
                frame(s, ABS_MT_SLOT, 3, ABS_MT_TRACKING_ID, 2, ABS_MT_POSITION_X, 2048, ABS_MT_POSITION_Y, 1024), 0f);
        // The first lifts; the second, still in slot 3, moves on.
        assertArrayEquals(new float[]{0.5f, 0.25f}, frame(s, ABS_MT_SLOT, 0, ABS_MT_TRACKING_ID, -1), 0f);
        assertArrayEquals(new float[]{0.5f, 0.5f}, frame(s, ABS_MT_SLOT, 3, ABS_MT_POSITION_Y, 2048), 0f);
    }

    @Test
    public void droppedEventsLiftEveryFinger() {
        TouchScreen.Slots s = slots();
        frame(s, ABS_MT_SLOT, 0, ABS_MT_TRACKING_ID, 1, ABS_MT_POSITION_X, 100, ABS_MT_POSITION_Y, 100);
        assertNull(s.event(EV_SYN, SYN_DROPPED, 0));
        assertNull("ignored until the report", s.event(EV_ABS, ABS_MT_POSITION_X, 200));
        assertArrayEquals(new float[0], s.event(EV_SYN, SYN_REPORT, 0), 0f);
        assertArrayEquals(new float[]{0.5f, 0.5f},
                frame(s, ABS_MT_TRACKING_ID, 2, ABS_MT_POSITION_X, 2048, ABS_MT_POSITION_Y, 2048), 0f);
    }

    @Test
    public void slotsOutOfRangeAreIgnored() {
        TouchScreen.Slots s = slots();
        assertNull(frame(s, ABS_MT_SLOT, 12, ABS_MT_TRACKING_ID, 1, ABS_MT_POSITION_X, 100));
    }
}
