// DeX on a computer: the phone's H.264 video, decoded with WebCodecs and drawn on the page's
// canvas. The page runs this file as a worker and hands the canvas over to it: there, a busy page
// does not hold up the picture, nor drawing the picture the mouse and keys. A browser that cannot
// gets it on the page itself (the page loads this file too). The worker also beats time for the
// page's pings, since a hidden tab's own timers can wait a minute.
"use strict";

/**
 * Shows the frames it is given on {@code canvas} (a canvas, or a worker's OffscreenCanvas): a
 * byte of flags (bit 0: key frame), the time stamp in microseconds (8 bytes, big-endian), then
 * the frame in Annex B. {@code askKey} is called when a key frame is wanted.
 */
function fdexVideo(canvas, askKey) {
  /**
   * Frames waiting to be decoded, half a second's, before this is behind for good and skips to
   * the next key frame. A shorter pile (the network or the computer held a few frames up, as in a
   * drag) is decoded in a moment; skipping it would cost the wait for a key frame.
   */
  const MAX_QUEUE = 30;

  let decoder = null;
  let codec = null;
  let needKey = true;
  /** Since when a skip, a decoder error or the page waits for a key frame (performance.now()); 0 if not. */
  let keySince = 0;
  let ctx = null;
  let stats = newStats();

  function newStats() {
    return { frames: 0, drawn: 0, skips: 0, lost: 0, keyWait: 0, queueMax: 0, drawMax: 0 };
  }

  /** Nothing more until a key frame, and the wait for it is timed. */
  function waitForKey() {
    needKey = true;
    if (!keySince) keySince = performance.now();
  }

  function frame(buf) {
    const bytes = new Uint8Array(buf);
    const key = (bytes[0] & 1) === 1;
    const timestamp = Number(new DataView(buf).getBigUint64(1));
    const data = bytes.subarray(9);
    stats.frames++;
    if (!decoder || decoder.state === "closed") open();
    if (key) {
      const c = codecOf(data);
      if (c && (c !== codec || decoder.state !== "configured")) {
        try {
          decoder.configure({ codec: c, optimizeForLatency: true });
          codec = c;
        } catch (err) {
          console.warn("decoder: " + err);
          close();
          askKey();
          return;
        }
      }
      if (decoder.state !== "configured") return;
      needKey = false;
      if (keySince) {
        stats.keyWait = Math.max(stats.keyWait, performance.now() - keySince);
        keySince = 0;
      }
    } else if (needKey || decoder.state !== "configured") {
      stats.lost++;
      askKey();
      return;
    }
    stats.queueMax = Math.max(stats.queueMax, decoder.decodeQueueSize);
    if (decoder.decodeQueueSize > MAX_QUEUE) {
      // Behind: skip ahead to a fresh picture instead of showing old ones late.
      stats.skips++;
      stats.lost++;
      waitForKey();
      askKey();
      return;
    }
    try {
      decoder.decode(new EncodedVideoChunk({ type: key ? "key" : "delta", timestamp, data }));
    } catch (err) {
      console.warn("decode: " + err);
      close();
      waitForKey();
      askKey();
    }
  }

  function open() {
    const d = new VideoDecoder({
      output: (f) => {
        if (canvas.width !== f.displayWidth || canvas.height !== f.displayHeight) {
          canvas.width = f.displayWidth;
          canvas.height = f.displayHeight;
        }
        // Not desynchronized: that can show half of one picture over the last, text torn across.
        if (!ctx) ctx = canvas.getContext("2d", { alpha: false });
        const t = performance.now();
        ctx.drawImage(f, 0, 0);
        stats.drawMax = Math.max(stats.drawMax, performance.now() - t);
        stats.drawn++;
        f.close();
      },
      error: (err) => {
        console.warn("decoder: " + err);
        if (decoder !== d) return;
        decoder = null;
        codec = null;
        waitForKey();
        askKey();
      },
    });
    decoder = d;
    codec = null;
    needKey = true;
  }

  function close() {
    if (decoder && decoder.state !== "closed") {
      try {
        decoder.close();
      } catch (err) {
        // closed
      }
    }
    decoder = null;
    codec = null;
    needKey = true;
  }

  return {
    frame,
    /** A new encoder: the decoder is set up again at its first key frame. */
    reset() {
      codec = null;
      needKey = true;
    },
    /** Nothing until a key frame: back after a drop, unlocked, or the tab shown again. */
    wantKey() {
      waitForKey();
    },
    close,
    /** Locked: nothing of DeX stays, not even its last picture. */
    black() {
      close();
      if (ctx) {
        ctx.fillStyle = "#000";
        ctx.fillRect(0, 0, canvas.width, canvas.height);
      }
    },
    /**
     * Since the last call: frames come, drawn, skipped to a key frame, not shown while waiting
     * for one, the longest wait for one, the longest decode queue and drawing (ms).
     */
    takeStats() {
      const s = stats;
      stats = newStats();
      return s;
    },
  };
}

/** "avc1.PPCCLL" from the frame's SPS: profile, constraints and level. */
function codecOf(data) {
  for (let i = 0; i + 6 < data.length; i++) {
    if (data[i] !== 0 || data[i + 1] !== 0 || data[i + 2] !== 1) continue;
    if ((data[i + 3] & 0x1f) === 7) {
      return "avc1." + hex(data[i + 4]) + hex(data[i + 5]) + hex(data[i + 6]);
    }
    i += 2;
  }
  return null;
}

function hex(b) {
  return (b < 16 ? "0" : "") + b.toString(16).toUpperCase();
}

if (typeof WorkerGlobalScope !== "undefined" && self instanceof WorkerGlobalScope) {
  (() => {
    /** The page pings the phone on this beat (it pings every other one). */
    const BEAT_MS = 1000;
    let video = null;

    onmessage = (e) => {
      const m = e.data;
      switch (m.op) {
        case "canvas":
          video = fdexVideo(m.canvas, () => postMessage({ op: "kf" }));
          break;
        case "frame":
          if (video) video.frame(m.buf);
          break;
        case "reset":
          if (video) video.reset();
          break;
        case "key":
          if (video) video.wantKey();
          break;
        case "close":
          if (video) video.close();
          break;
        case "black":
          if (video) video.black();
          break;
        case "stats":
          postMessage({ op: "stats", s: video ? video.takeStats() : null });
          break;
        default:
          break;
      }
    };

    setInterval(() => postMessage({ op: "beat" }), BEAT_MS);
    postMessage({ op: "ready", ok: typeof VideoDecoder === "function" && typeof OffscreenCanvas === "function" });
  })();
}
