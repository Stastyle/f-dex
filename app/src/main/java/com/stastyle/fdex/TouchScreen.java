package com.stastyle.fdex;

import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone's touchscreen, read straight from the kernel's input devices (which the shell user may
 * read) for the touchpad. Android's accessibility input filter, on whenever an accessibility
 * service filters input, lets one input device stream at a time: once the virtual mouse moves, it
 * cancels the finger's touch and drops the rest of it, so the touchpad's own touch events end
 * after the first move. Read here, below that filter, the whole stroke is there. Only while the
 * touchpad is open; reading leaves the touches to Android as they are.
 */
final class TouchScreen {

    /** Where the fingers go. */
    interface Sink {
        /** The fingers down after a change, as {@link Slots#fingers} gives them; false to stop. */
        boolean fingers(float[] xy);
    }

    // linux/input-event-codes.h
    static final int EV_SYN = 0;
    static final int EV_ABS = 3;
    static final int SYN_REPORT = 0;
    static final int SYN_DROPPED = 3;
    static final int ABS_MT_SLOT = 0x2f;
    static final int ABS_MT_POSITION_X = 0x35;
    static final int ABS_MT_POSITION_Y = 0x36;
    static final int ABS_MT_TRACKING_ID = 0x39;

    private static final int MAX_SLOTS = 32;
    /** How long a read waits for touches before it looks whether to stop. */
    private static final int POLL_MS = 250;

    /** A touch panel: a multi-touch protocol B device on the screen itself. */
    static final class Panel {
        final String path, name;
        final int minX, maxX, minY, maxY, slots;

        Panel(String path, String name, int minX, int maxX, int minY, int maxY, int slots) {
            this.path = path;
            this.name = name;
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.slots = slots;
        }

        @Override
        public String toString() {
            return path + " " + name + " " + minX + ".." + maxX + "x" + minY + ".." + maxY;
        }
    }

    private static final Pattern DEVICE = Pattern.compile("^add device \\d+: (\\S+)");
    private static final Pattern NAME = Pattern.compile("^\\s*name:\\s*\"(.*)\"");
    private static final Pattern AXIS = Pattern.compile(
            "(ABS_MT_SLOT|ABS_MT_POSITION_X|ABS_MT_POSITION_Y)\\s*:\\s*value -?\\d+, min (-?\\d+), max (-?\\d+)");

    /**
     * The touch panels in {@code getevent -pl} output: devices on the screen (INPUT_PROP_DIRECT)
     * with multi-touch slots and positions. A touchpad (INPUT_PROP_POINTER) is not one.
     */
    static List<Panel> panels(String geteventPl) {
        List<Panel> out = new ArrayList<>();
        String path = null, name = "";
        int[] axes = null;  // slot max, x min, x max, y min, y max; MIN_VALUE when absent
        boolean direct = false;
        for (String line : (geteventPl + "\nadd device 0: end").split("\n")) {
            Matcher m = DEVICE.matcher(line);
            if (m.find()) {
                if (path != null && direct && axes[0] >= 0 && axes[1] != Integer.MIN_VALUE
                        && axes[3] != Integer.MIN_VALUE) {
                    out.add(new Panel(path, name, axes[1], axes[2], axes[3], axes[4],
                            Math.min(axes[0] + 1, MAX_SLOTS)));
                }
                path = m.group(1);
                name = "";
                axes = new int[]{-1, Integer.MIN_VALUE, 0, Integer.MIN_VALUE, 0};
                direct = false;
                continue;
            }
            if (path == null) continue;
            if ((m = NAME.matcher(line)).find()) {
                name = m.group(1);
            } else if ((m = AXIS.matcher(line)).find()) {
                int min = Integer.parseInt(m.group(2)), max = Integer.parseInt(m.group(3));
                switch (m.group(1)) {
                    case "ABS_MT_SLOT":
                        axes[0] = max;
                        break;
                    case "ABS_MT_POSITION_X":
                        axes[1] = min;
                        axes[2] = max;
                        break;
                    default:
                        axes[3] = min;
                        axes[4] = max;
                }
            } else if (line.trim().equals("INPUT_PROP_DIRECT")) {
                direct = true;
            }
        }
        return out;
    }

    /** One panel's multi-touch protocol B slots. Not thread-safe. */
    static final class Slots {
        private final Panel panel;
        private final boolean[] down;
        private final int[] x, y;
        private int slot;
        private boolean changed, dropped;

        Slots(Panel panel) {
            this.panel = panel;
            down = new boolean[panel.slots];
            x = new int[panel.slots];
            y = new int[panel.slots];
        }

        /** Takes one event; at a SYN_REPORT that changed the fingers, returns them, else null. */
        float[] event(int type, int code, int value) {
            if (type == EV_SYN) {
                if (code == SYN_DROPPED) {
                    // The kernel lost events; without them a finger could stay down for good.
                    // All up, then: the next touch starts afresh.
                    dropped = true;
                    return null;
                }
                if (code != SYN_REPORT) return null;
                if (dropped) {
                    dropped = false;
                    Arrays.fill(down, false);
                    changed = false;
                    return fingers();
                }
                if (!changed) return null;
                changed = false;
                return fingers();
            }
            if (type != EV_ABS || dropped) return null;
            if (code == ABS_MT_SLOT) {
                slot = value;
                return null;
            }
            if (slot < 0 || slot >= down.length) return null;
            switch (code) {
                case ABS_MT_TRACKING_ID:
                    down[slot] = value >= 0;
                    changed = true;
                    break;
                case ABS_MT_POSITION_X:
                    x[slot] = value;
                    changed = true;
                    break;
                case ABS_MT_POSITION_Y:
                    y[slot] = value;
                    changed = true;
                    break;
            }
            return null;
        }

        /**
         * The fingers down, as x0, y0, x1, y1, …: each a fraction of the panel's width or height,
         * from its top-left corner in the screen's natural orientation (as Android scales the
         * panel to the screen); empty once the last finger lifts.
         */
        float[] fingers() {
            int n = 0;
            for (boolean d : down) if (d) n++;
            float[] xy = new float[n * 2];
            float w = panel.maxX - panel.minX + 1f, h = panel.maxY - panel.minY + 1f;
            int i = 0;
            for (int s = 0; s < down.length; s++) {
                if (!down[s]) continue;
                xy[i++] = (x[s] - panel.minX) / w;
                xy[i++] = (y[s] - panel.minY) / h;
            }
            return xy;
        }
    }

    private final List<Panel> panels;
    private final FileDescriptor[] fds;
    private final Sink sink;
    private volatile boolean running = true;

    private TouchScreen(List<Panel> panels, FileDescriptor[] fds, Sink sink) {
        this.panels = panels;
        this.fds = fds;
        this.sink = sink;
    }

    /** Starts reading every touch panel into {@code sink}, until {@link #stop}. */
    static TouchScreen open(Sink sink) throws IOException, ErrnoException {
        List<Panel> panels = panels(geteventPl());
        if (panels.isEmpty()) throw new IOException("no touch panel among the input devices");
        FileDescriptor[] fds = new FileDescriptor[panels.size()];
        try {
            for (int i = 0; i < fds.length; i++) {
                fds[i] = Os.open(panels.get(i).path,
                        OsConstants.O_RDONLY | OsConstants.O_NONBLOCK | OsConstants.O_CLOEXEC, 0);
            }
        } catch (ErrnoException e) {
            closeAll(fds);
            throw e;
        }
        TouchScreen t = new TouchScreen(panels, fds, sink);
        Thread thread = new Thread(t::run, "fdex-touch");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
        return t;
    }

    /** Stops reading, within a poll's wait. */
    void stop() {
        running = false;
    }

    @Override
    public String toString() {
        return panels.toString();
    }

    private void run() {
        // struct input_event: a timeval (two longs), then u16 type, u16 code, s32 value.
        int size = Process.is64Bit() ? 24 : 16;
        int at = size - 8;
        byte[] buf = new byte[size * 64];
        ByteBuffer events = ByteBuffer.wrap(buf).order(ByteOrder.nativeOrder());
        Slots[] slots = new Slots[fds.length];
        StructPollfd[] polls = new StructPollfd[fds.length];
        for (int i = 0; i < fds.length; i++) {
            slots[i] = new Slots(panels.get(i));
            polls[i] = new StructPollfd();
            polls[i].fd = fds[i];
            polls[i].events = (short) OsConstants.POLLIN;
        }
        try {
            while (running) {
                if (Os.poll(polls, POLL_MS) <= 0) continue;
                for (int i = 0; i < fds.length && running; i++) {
                    if ((polls[i].revents & OsConstants.POLLIN) == 0) continue;
                    int n;
                    try {
                        n = Os.read(fds[i], buf, 0, buf.length);
                    } catch (ErrnoException e) {
                        if (e.errno == OsConstants.EAGAIN) continue;
                        throw e;
                    }
                    for (int off = 0; off + size <= n; off += size) {
                        float[] xy = slots[i].event(events.getShort(off + at) & 0xffff,
                                events.getShort(off + at + 2) & 0xffff, events.getInt(off + at + 4));
                        if (xy != null && !sink.fingers(xy)) {
                            running = false;
                            break;
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(FdexDisplayService.TAG, "touchscreen read: " + e);
        } finally {
            closeAll(fds);
        }
    }

    private static void closeAll(FileDescriptor[] fds) {
        for (FileDescriptor fd : fds) {
            if (fd == null) continue;
            try {
                Os.close(fd);
            } catch (ErrnoException ignored) {
            }
        }
    }

    /** The input devices with their axes and properties, as the shell's getevent lists them. */
    private static String geteventPl() throws IOException {
        java.lang.Process p = new ProcessBuilder("getevent", "-pl").redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) out.append(line).append('\n');
        }
        try {
            p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return out.toString();
    }
}
