// DeX on a computer: the page the phone serves. It lets the computer in with the PIN, shows the
// phone's H.264 stream of the DeX desktop with WebCodecs, plays the phone's sound, and sends the
// mouse, wheel and keys back. Messages are JSON text; video and sound come as binary: a byte of
// flags (bit 0: key frame, bit 1: sound), the time stamp in microseconds (8 bytes, big-endian),
// then the frame in Annex B, or one Opus packet (48 kHz stereo, 20 ms).
"use strict";

(() => {
  const $ = (id) => document.getElementById(id);
  const door = $("door");
  const stage = $("stage");
  const canvas = $("screen");
  const bar = $("bar");
  const pin = $("pin");

  /** The phone's pass for this tab: back in after a reload or a drop without the PIN. */
  const TOKEN = "fdex.token";
  // Modifier bits, as PcKeys reads them.
  const SHIFT = 1, CTRL = 2, ALT = 4, META = 8;
  const PING_MS = 2000;
  /** No answer to pings this long: the phone is gone, whatever the socket thinks. */
  const DEAD_MS = 7000;
  /** Asks for a key frame at most this often. */
  const KEY_FRAME_MS = 1000;
  /** Wait before each try to reconnect, and for how long to keep trying (the phone waits 30 s). */
  const RETRY_MS = [300, 1000, 2000, 3000, 5000];
  const RETRY_FOR_MS = 40000;
  /** Mouse moves go out at most this often. */
  const MOVE_MS = 8;
  /** Frames waiting to be decoded before this page skips to the next key frame. */
  const MAX_QUEUE = 6;
  /** MouseEvent.buttons bit of each MouseEvent.button. */
  const BUTTON_BITS = [1, 4, 2, 8, 16];
  /** The sound switch, kept across visits: "off" leaves the sound on the phone. */
  const SOUND = "fdex.sound";
  const SOUND_RATE = 48000;
  /** Sound plays this far behind its arrival, to ride out the network; more after drops. */
  const SOUND_LEAD_S = 0.06;
  const SOUND_LEAD_MAX_S = 0.24;
  /** Queued this much beyond the lead, the sound is late (a burst after a stall): skip ahead. */
  const SOUND_SLACK_S = 0.1;
  /** Ran dry again within this long: the network needs a longer lead. */
  const SOUND_DRY_MS = 10000;

  let ws = null;
  /** The phone said why it is over: no reconnecting. */
  let ended = false;
  /** DeX is on this page (the stage shows), also while reconnecting. */
  let inside = false;
  let retries = 0;
  let retryUntil = 0;
  let retryTimer = 0;

  let decoder = null;
  let codec = null;
  let needKey = true;
  let lastKeyAsk = 0;
  let videoW = 0, videoH = 0;
  let ctx = null;

  let pingTimer = 0;
  let lastPong = 0;
  let rtt = -1;
  let shown = 0;
  let fps = 0;
  let statsTimer = 0;

  const keysDown = new Set();
  const held = new Set();
  let pendingMove = null;
  let lastMoveAt = 0;
  let moveTimer = 0;
  let wheel = null;
  let wheelTimer = 0;
  let sizeTimer = 0;
  let barTimer = 0;

  const canHear = typeof AudioDecoder !== "undefined" && typeof AudioContext !== "undefined";
  let soundWanted = canHear && localStorage.getItem(SOUND) !== "off";
  /** The phone said its sound comes (null: not said yet). */
  let soundComes = null;
  let audio = null;
  let audioDecoder = null;
  let playAt = 0;
  let lead = SOUND_LEAD_S;
  let lastDry = 0;

  // ---- The door: PIN, waiting, why not ----

  function doorPin(error) {
    showDoor();
    $("door-text").hidden = false;
    $("pin-form").hidden = false;
    $("waiting").hidden = true;
    $("again").hidden = true;
    setError(error);
    pin.value = "";
    pin.focus();
  }

  function doorWait(text) {
    showDoor();
    $("door-text").hidden = true;
    $("pin-form").hidden = true;
    $("waiting").hidden = false;
    $("waiting-text").textContent = text;
    $("again").hidden = true;
    setError(null);
  }

  function doorEnd(text) {
    showDoor();
    $("door-text").hidden = true;
    $("pin-form").hidden = true;
    $("waiting").hidden = true;
    $("again").hidden = false;
    setError(text);
    $("again").focus();
  }

  function setError(text) {
    $("door-error").hidden = !text;
    $("door-error").textContent = text || "";
  }

  function showDoor() {
    if (inside) leaveStage();
    door.hidden = false;
  }

  pin.addEventListener("input", () => {
    const digits = pin.value.replace(/\D/g, "").slice(0, 6);
    pin.value = digits.length > 3 ? digits.slice(0, 3) + " " + digits.slice(3) : digits;
    if (digits.length === 6) submitPin();
  });

  $("pin-form").addEventListener("submit", (e) => {
    e.preventDefault();
    submitPin();
  });

  function submitPin() {
    const digits = pin.value.replace(/\D/g, "");
    if (digits.length !== 6) {
      setError("The PIN has 6 digits.");
      pin.focus();
      return;
    }
    doorWait("Checking the PIN…");
    connect(digits);
  }

  $("again").addEventListener("click", () => {
    if (sessionStorage.getItem(TOKEN)) {
      doorWait("Connecting…");
      connect(null);
    } else {
      doorPin(null);
    }
  });

  // ---- The connection ----

  function connect(typedPin) {
    clearTimeout(retryTimer);
    abandon();
    ended = false;
    const s = new WebSocket("wss://" + location.host + "/ws");
    s.binaryType = "arraybuffer";
    ws = s;
    s.onopen = () => {
      send(hello(typedPin));
      startPing();
    };
    s.onmessage = (e) => {
      if (s !== ws) return;
      if (typeof e.data === "string") {
        let m;
        try {
          m = JSON.parse(e.data);
        } catch (err) {
          return;
        }
        message(m);
      } else {
        frame(e.data);
      }
    };
    s.onclose = () => {
      if (s === ws) closed();
    };
  }

  function hello(typedPin) {
    const m = Object.assign({ t: "hello", sound: soundWanted }, windowSize());
    const token = sessionStorage.getItem(TOKEN);
    if (token) m.token = token;
    if (typedPin) m.pin = typedPin;
    return m;
  }

  /** Lets go of the socket without waiting for it to close. */
  function abandon() {
    if (!ws) return;
    const s = ws;
    ws = null;
    s.onopen = s.onmessage = s.onclose = null;
    try {
      s.close();
    } catch (err) {
      // closed already
    }
  }

  function send(m) {
    if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(m));
  }

  function message(m) {
    switch (m.t) {
      case "pin":
        ended = true;
        sessionStorage.removeItem(TOKEN);
        doorPin(null);
        break;
      case "denied":
        ended = true;
        doorPin(m.left > 0
          ? "Wrong PIN. " + m.left + (m.left === 1 ? " try" : " tries") + " left."
          : "Wrong PIN.");
        break;
      case "locked":
        ended = true;
        doorEnd("Too many wrong PINs. On the phone, stop DeX on a computer and start it again for a new PIN.");
        break;
      case "busy":
        ended = true;
        doorEnd("Another computer is using DeX, or the phone is still answering one. Try again in a moment.");
        break;
      case "asking":
        doorWait("On the phone, tap Allow for this computer.");
        break;
      case "refused":
        ended = true;
        sessionStorage.removeItem(TOKEN);
        doorPin("The phone did not allow this computer. To try again, type the new PIN shown on the phone.");
        break;
      case "stopped":
        ended = true;
        stopped(m.reason);
        break;
      case "welcome":
        sessionStorage.setItem(TOKEN, m.token);
        retries = 0;
        retryUntil = 0;
        enterStage();
        break;
      case "video":
        newVideo(m.w, m.h);
        break;
      case "sound":
        soundComes = !!m.on;
        if (!soundComes) resetSound();
        soundButton();
        break;
      case "pong":
        lastPong = performance.now();
        rtt = Math.max(0, Math.round(lastPong - m.n));
        break;
      default:
        break;
    }
  }

  function stopped(reason) {
    switch (reason) {
      case "stopped":
        sessionStorage.removeItem(TOKEN);
        doorEnd("DeX on a computer was stopped on the phone.");
        break;
      case "replaced":
        doorEnd("DeX opened in another tab or window.");
        break;
      case "dex":
        doorEnd("DeX stopped on the phone.");
        break;
      case "encoder":
        doorEnd("The phone could not make the video.");
        break;
      case "gone":
        doorEnd("The connection was lost for too long.");
        break;
      case "bye":
        doorEnd("Disconnected.");
        break;
      default:
        doorEnd("DeX on this computer ended.");
        break;
    }
  }

  /** The socket closed without the phone saying why: a drop, so try again for a while. */
  function closed() {
    ws = null;
    stopPing();
    releaseAll(false);
    if (ended) return;
    const now = performance.now();
    if (inside) {
      if (!retryUntil) retryUntil = now + RETRY_FOR_MS;
      if (now < retryUntil) {
        showNotice("Reconnecting…");
        retryTimer = setTimeout(() => connect(null), RETRY_MS[Math.min(retries++, RETRY_MS.length - 1)]);
        return;
      }
    }
    retryUntil = 0;
    doorEnd(inside
      ? "Lost the connection to the phone. Check that it is still on the same network."
      : "Cannot reach the phone. Check that DeX on a computer is still on, and that this computer is on the same network.");
  }

  function startPing() {
    stopPing();
    lastPong = performance.now();
    pingTimer = setInterval(() => {
      const now = performance.now();
      if (now - lastPong > DEAD_MS) {
        // The socket can take minutes to notice a phone that walked away.
        abandon();
        closed();
        return;
      }
      send({ t: "ping", n: Math.round(now) });
    }, PING_MS);
  }

  function stopPing() {
    clearInterval(pingTimer);
    pingTimer = 0;
  }

  // ---- The stage ----

  function enterStage() {
    hideNotice();
    if (inside) {
      needKey = true;
      return;
    }
    inside = true;
    door.hidden = true;
    stage.hidden = false;
    layout();
    canvas.focus();
    showBar(4000);
    wakeSound();
    if (!history.state || !history.state.fdex) history.pushState({ fdex: 1 }, "");
    statsTimer = setInterval(stats, 1000);
    stats();
  }

  function leaveStage() {
    inside = false;
    stage.hidden = true;
    hideNotice();
    clearInterval(statsTimer);
    closeDecoder();
    resetSound();
    soundComes = null;
    if (audio) audio.suspend().catch(() => {});
    videoW = videoH = 0;
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  }

  function showNotice(text) {
    $("notice-text").textContent = text;
    $("notice").hidden = false;
    $("state-dot").className = "dot busy";
  }

  function hideNotice() {
    $("notice").hidden = true;
  }

  function stats() {
    fps = shown;
    shown = 0;
    const dot = $("state-dot");
    if (!$("notice").hidden) return;
    if (!ctx) {
      dot.className = "dot busy";
      $("state").textContent = "Starting DeX…";
      return;
    }
    dot.className = "dot on";
    $("state").textContent = (rtt >= 0 ? rtt + " ms · " : "") + fps + " fps";
  }

  /** Fits the picture in the window, with bars on the sides or above and below if the shapes differ. */
  function layout() {
    const vw = window.innerWidth, vh = window.innerHeight;
    const w = videoW || vw, h = videoH || vh;
    const s = Math.min(vw / w, vh / h);
    const cw = Math.round(w * s), ch = Math.round(h * s);
    canvas.style.width = cw + "px";
    canvas.style.height = ch + "px";
    canvas.style.left = Math.floor((vw - cw) / 2) + "px";
    canvas.style.top = Math.floor((vh - ch) / 2) + "px";
  }

  function windowSize() {
    return {
      w: Math.round(window.innerWidth),
      h: Math.round(window.innerHeight),
      dpr: window.devicePixelRatio || 1,
    };
  }

  window.addEventListener("resize", () => {
    if (!inside) return;
    layout();
    // The phone makes a new encoder for a new size: only once the window stops changing.
    clearTimeout(sizeTimer);
    sizeTimer = setTimeout(() => send(Object.assign({ t: "size" }, windowSize())), 400);
  });

  window.addEventListener("popstate", () => {
    // The mouse's back button belongs to DeX; Disconnect leaves.
    if (inside) history.pushState({ fdex: 1 }, "");
  });

  $("full").addEventListener("click", () => {
    if (document.fullscreenElement) {
      document.exitFullscreen().catch(() => {});
      return;
    }
    document.documentElement.requestFullscreen({ navigationUI: "hide" }).then(() => {
      // Esc, the Windows key and Alt+Tab go to DeX; holding Esc leaves full screen.
      if (navigator.keyboard && navigator.keyboard.lock) navigator.keyboard.lock().catch(() => {});
    }).catch(() => {});
    canvas.focus();
  });

  document.addEventListener("fullscreenchange", () => {
    $("full").textContent = document.fullscreenElement ? "Exit full screen" : "Full screen";
    if (!document.fullscreenElement && navigator.keyboard && navigator.keyboard.unlock) navigator.keyboard.unlock();
    canvas.focus();
  });

  /** Disconnect: the phone ends DeX at once, also while this page is reconnecting. */
  $("leave").addEventListener("click", () => {
    const reconnecting = retryUntil > 0;
    clearTimeout(retryTimer);
    retryUntil = 0;
    ended = true;
    let s = ws;
    ws = null;
    stopPing();
    if (!s && reconnecting && sessionStorage.getItem(TOKEN)) s = new WebSocket("wss://" + location.host + "/ws");
    if (s) goodbye(s);
    doorEnd("Disconnected.");
  });

  /** Says "bye" on {@code s} (after "hello", if it is still opening), then closes it. */
  function goodbye(s) {
    s.onmessage = s.onclose = null;
    const bye = () => {
      s.send(JSON.stringify({ t: "bye" }));
      // Let "bye" go out before the socket closes.
      setTimeout(() => s.close(), 100);
    };
    if (s.readyState === WebSocket.OPEN) {
      s.onopen = null;
      bye();
    } else if (s.readyState === WebSocket.CONNECTING) {
      s.onopen = () => {
        s.send(JSON.stringify(hello(null)));
        bye();
      };
    }
  }

  function showBar(ms) {
    bar.classList.remove("away");
    clearTimeout(barTimer);
    if (ms) barTimer = setTimeout(hideBar, ms);
  }

  function hideBar() {
    if (bar.matches(":hover")) return;
    bar.classList.add("away");
  }

  stage.addEventListener("mousemove", (e) => {
    if (e.clientY < 6) showBar(2500);
  });
  bar.addEventListener("mouseleave", () => showBar(1500));

  // ---- Video ----

  function newVideo(w, h) {
    videoW = w;
    videoH = h;
    // A new encoder: set the decoder up again at its first key frame.
    codec = null;
    needKey = true;
    layout();
  }

  function frame(buf) {
    if (!inside || buf.byteLength < 10) return;
    const bytes = new Uint8Array(buf);
    if (bytes[0] & 2) {
      soundPacket(buf);
      return;
    }
    const key = (bytes[0] & 1) === 1;
    const timestamp = Number(new DataView(buf).getBigUint64(1));
    const data = bytes.subarray(9);
    if (!decoder || decoder.state === "closed") openDecoder();
    if (key) {
      const c = codecOf(data);
      if (c && (c !== codec || decoder.state !== "configured")) {
        try {
          decoder.configure({ codec: c, optimizeForLatency: true });
          codec = c;
        } catch (err) {
          console.warn("decoder: " + err);
          closeDecoder();
          askKeyFrame();
          return;
        }
      }
      if (decoder.state !== "configured") return;
      needKey = false;
    } else if (needKey || decoder.state !== "configured") {
      askKeyFrame();
      return;
    }
    if (decoder.decodeQueueSize > MAX_QUEUE) {
      // Behind: skip ahead to a fresh picture instead of showing old ones late.
      needKey = true;
      askKeyFrame();
      return;
    }
    try {
      decoder.decode(new EncodedVideoChunk({ type: key ? "key" : "delta", timestamp, data }));
    } catch (err) {
      console.warn("decode: " + err);
      closeDecoder();
      askKeyFrame();
    }
  }

  function openDecoder() {
    decoder = new VideoDecoder({
      output: (f) => {
        if (canvas.width !== f.displayWidth || canvas.height !== f.displayHeight) {
          canvas.width = f.displayWidth;
          canvas.height = f.displayHeight;
        }
        // Not desynchronized: that can show half of one picture over the last, text torn across.
        if (!ctx) ctx = canvas.getContext("2d", { alpha: false });
        ctx.drawImage(f, 0, 0);
        f.close();
        shown++;
      },
      error: (err) => {
        console.warn("decoder: " + err);
        decoder = null;
        codec = null;
        needKey = true;
        askKeyFrame();
      },
    });
    codec = null;
    needKey = true;
  }

  function closeDecoder() {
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

  function askKeyFrame() {
    const now = performance.now();
    if (now - lastKeyAsk < KEY_FRAME_MS) return;
    lastKeyAsk = now;
    send({ t: "kf" });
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

  // ---- Sound ----

  /** The sound switch: on, the phone's sound plays here and the phone is silent. */
  $("sound").addEventListener("click", () => {
    soundWanted = !soundWanted;
    localStorage.setItem(SOUND, soundWanted ? "on" : "off");
    if (soundWanted) {
      wakeSound();
    } else {
      resetSound();
      if (audio) audio.suspend().catch(() => {});
    }
    soundComes = null;
    soundButton();
    send({ t: "sound", on: soundWanted });
    canvas.focus();
  });

  function soundButton() {
    const b = $("sound");
    b.hidden = !canHear;
    b.setAttribute("aria-pressed", soundWanted ? "true" : "false");
    if (!soundWanted) {
      b.textContent = "Sound off";
      b.title = "The phone plays its own sound. Click to hear it here.";
    } else if (soundComes === false) {
      b.textContent = "No sound";
      b.title = "The phone could not send its sound. Click twice to try again.";
    } else if (audio && audio.state !== "running") {
      b.textContent = "Click for sound";
      b.title = "The browser plays sound only after a click on the page.";
    } else {
      b.textContent = "Sound on";
      b.title = "The phone's sound plays here, and the phone is silent. Click to leave it on the phone.";
    }
  }

  /** Browsers start sound only after a click or a key on the page: called from those. */
  function wakeSound() {
    if (!soundWanted || !inside) return;
    if (!audio) {
      try {
        audio = new AudioContext({ sampleRate: SOUND_RATE, latencyHint: "interactive" });
      } catch (err) {
        console.warn("sound: " + err);
        return;
      }
      audio.onstatechange = soundButton;
      soundButton();
    }
    if (audio.state === "suspended") audio.resume().catch(() => {});
  }

  function soundPacket(buf) {
    if (!soundWanted || !audio || audio.state !== "running") return;
    if (!audioDecoder || audioDecoder.state === "closed") {
      try {
        audioDecoder = new AudioDecoder({
          output: play,
          error: (err) => {
            console.warn("sound: " + err);
            audioDecoder = null;
          },
        });
        audioDecoder.configure({ codec: "opus", sampleRate: SOUND_RATE, numberOfChannels: 2 });
      } catch (err) {
        console.warn("sound: " + err);
        audioDecoder = null;
        return;
      }
    }
    if (audioDecoder.decodeQueueSize > 10) return;
    const timestamp = Number(new DataView(buf).getBigUint64(1));
    try {
      audioDecoder.decode(new EncodedAudioChunk({ type: "key", timestamp, data: new Uint8Array(buf, 9) }));
    } catch (err) {
      console.warn("sound: " + err);
      resetSound();
    }
  }

  /** One decoded packet, right after the one before, a little behind now. */
  function play(data) {
    const ctx = audio;
    if (!ctx || !soundWanted || !inside) {
      data.close();
      return;
    }
    const b = ctx.createBuffer(data.numberOfChannels, data.numberOfFrames, data.sampleRate);
    for (let c = 0; c < data.numberOfChannels; c++) {
      data.copyTo(b.getChannelData(c), { planeIndex: c, format: "f32-planar" });
    }
    data.close();
    const now = ctx.currentTime;
    if (playAt < now) {
      // Ran dry: the network paused, or this is the start. Twice in a while: wait longer.
      const t = performance.now();
      if (playAt > 0 && t - lastDry < SOUND_DRY_MS) lead = Math.min(SOUND_LEAD_MAX_S, lead + 0.02);
      if (playAt > 0) lastDry = t;
      playAt = now + lead;
    } else if (playAt - now > lead + SOUND_SLACK_S) {
      return;  // late: let what is queued play out, and catch up to now
    }
    const src = ctx.createBufferSource();
    src.buffer = b;
    src.connect(ctx.destination);
    src.start(playAt);
    playAt += b.duration;
  }

  function resetSound() {
    if (audioDecoder && audioDecoder.state !== "closed") {
      try {
        audioDecoder.close();
      } catch (err) {
        // closed
      }
    }
    audioDecoder = null;
    playAt = 0;
  }

  // ---- The mouse ----

  function mods(e) {
    return (e.shiftKey ? SHIFT : 0) | (e.ctrlKey ? CTRL : 0) | (e.altKey ? ALT : 0) | (e.metaKey ? META : 0);
  }

  /** Where {@code e} is on the picture, 0..1 across and down. */
  function spot(e) {
    const r = canvas.getBoundingClientRect();
    return { x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height };
  }

  function pointer(t, e, button) {
    const p = spot(e);
    const m = { t, x: round(p.x), y: round(p.y), m: mods(e) };
    if (button !== undefined) m.b = button;
    send(m);
  }

  function round(v) {
    return Math.round(v * 100000) / 100000;
  }

  function press(e, button) {
    if (held.has(button)) return;
    held.add(button);
    flushMove();
    pointer("down", e, button);
  }

  function release(e, button) {
    if (!held.delete(button)) return;
    flushMove();
    pointer("up", e, button);
  }

  canvas.addEventListener("pointerdown", (e) => {
    e.preventDefault();
    canvas.focus();
    wakeSound();
    try {
      canvas.setPointerCapture(e.pointerId);
    } catch (err) {
      // a pointer that is gone
    }
    press(e, e.button);
  });

  canvas.addEventListener("pointermove", (e) => {
    if (e.button >= 0 && e.button < BUTTON_BITS.length) {
      // A second button pressed or let go while one is down comes as a move.
      if (e.buttons & BUTTON_BITS[e.button]) press(e, e.button);
      else release(e, e.button);
      return;
    }
    pendingMove = e;
    const now = performance.now();
    if (now - lastMoveAt >= MOVE_MS) flushMove();
    else if (!moveTimer) moveTimer = setTimeout(flushMove, MOVE_MS - (now - lastMoveAt));
  });

  function flushMove() {
    clearTimeout(moveTimer);
    moveTimer = 0;
    const e = pendingMove;
    pendingMove = null;
    if (!e) return;
    lastMoveAt = performance.now();
    pointer("move", e);
  }

  canvas.addEventListener("pointerup", (e) => {
    e.preventDefault();
    release(e, e.button);
  });

  canvas.addEventListener("pointercancel", (e) => {
    for (const b of Array.from(held)) release(e, b);
  });

  canvas.addEventListener("contextmenu", (e) => e.preventDefault());
  // The side buttons are DeX's back and forward, not the browser's.
  for (const type of ["mousedown", "mouseup", "auxclick"]) {
    canvas.addEventListener(type, (e) => {
      if (e.button > 0) e.preventDefault();
    });
  }

  canvas.addEventListener("wheel", (e) => {
    e.preventDefault();  // also Ctrl+wheel: DeX zooms, not the browser
    // Notches: a mouse wheel's step is 100 pixels or 3 lines; a touchpad sends fractions.
    const k = e.deltaMode === 1 ? 1 / 3 : e.deltaMode === 2 ? 3 : 1 / 100;
    if (!wheel) wheel = { dx: 0, dy: 0 };
    wheel.dx += e.deltaX * k;
    wheel.dy += e.deltaY * k;
    wheel.e = e;
    if (!wheelTimer) wheelTimer = setTimeout(flushWheel, 16);
  }, { passive: false });

  function flushWheel() {
    wheelTimer = 0;
    const w = wheel;
    wheel = null;
    if (!w) return;
    const clamp = (v) => Math.max(-50, Math.min(50, Math.round(v * 100) / 100));
    const p = spot(w.e);
    send({ t: "wheel", x: round(p.x), y: round(p.y), dx: clamp(w.dx), dy: clamp(w.dy), m: mods(w.e) });
  }

  // ---- The keyboard ----

  window.addEventListener("keydown", (e) => {
    if (!inside || e.isComposing || e.keyCode === 229) return;
    wakeSound();
    if (e.code === "F11") return;  // the browser's full screen
    const altGr = e.getModifierState && e.getModifierState("AltGraph");
    const printable = Array.from(e.key).length === 1;
    if (printable && ((!e.ctrlKey && !e.altKey && !e.metaKey) || altGr)) {
      // A character, in the computer's own layout (Hebrew too): DeX types the same character.
      e.preventDefault();
      send({ t: "text", s: e.key });
      return;
    }
    if (e.key === "Dead" || !e.code) return;
    // Enter, arrows, shortcuts: the key itself, by its place on the keyboard.
    e.preventDefault();
    keysDown.add(e.code);
    send({ t: "key", c: e.code, d: true, m: mods(e) });
  }, true);

  window.addEventListener("keyup", (e) => {
    if (!keysDown.delete(e.code)) return;
    e.preventDefault();
    send({ t: "key", c: e.code, d: false, m: mods(e) });
  }, true);

  /** Lets go of everything held down, here and (if {@code tell}) in DeX. */
  function releaseAll(tell) {
    keysDown.clear();
    held.clear();
    if (tell) send({ t: "blur" });
  }

  window.addEventListener("blur", () => releaseAll(true));
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) releaseAll(true);
  });

  // ---- Start ----

  soundButton();
  if (!window.isSecureContext || typeof VideoDecoder === "undefined") {
    $("no-codecs").hidden = false;
    $("pin-go").disabled = true;
    pin.disabled = true;
  } else if (sessionStorage.getItem(TOKEN)) {
    doorWait("Connecting…");
    connect(null);
  } else {
    doorPin(null);
  }
})();
