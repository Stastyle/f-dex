// DeX on a computer: the page the phone serves. It lets the computer in with the PIN, shows the
// phone's H.264 stream of the DeX desktop with WebCodecs (video.js, in a worker), plays the
// phone's sound, and sends the mouse, wheel and keys back. Messages are JSON text; video and
// sound come as binary: a byte of flags (bit 0: key frame, bit 1: sound), the time stamp in
// microseconds (8 bytes, big-endian), then the frame in Annex B, or one Opus packet (48 kHz
// stereo, 20 ms). Files dropped on DeX go to the phone, files the phone shares download here, and
// text copied on one side pastes on the other.
"use strict";

(() => {
  const $ = (id) => document.getElementById(id);
  const door = $("door");
  const stage = $("stage");
  const canvas = $("screen");
  const pin = $("pin");
  const code = $("code");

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
  /** The video worker not ready this long: the video goes on this page. */
  const WORKER_WAIT_MS = 3000;
  /** How this page keeps up goes to the phone's log at most this often, when it is slow. */
  const STATS_MS = 30000;
  /** A video frame drawn this slowly, or the page busy this long, is slow (ms). */
  const SLOW_DRAW_MS = 8;
  const SLOW_TASK_MS = 100;
  /** A key frame that came this late (ms) after it was wanted is worth the phone's log. */
  const SLOW_KEY_MS = 250;
  /** MouseEvent.buttons bit of each MouseEvent.button. */
  const BUTTON_BITS = [1, 4, 2, 8, 16];
  const SOUND_RATE = 48000;
  /** Sound plays this far behind its arrival, to ride out the network; more after drops. */
  const SOUND_LEAD_S = 0.06;
  const SOUND_LEAD_MAX_S = 0.24;
  /** Queued this much beyond the lead, the sound is late (a burst after a stall): skip ahead. */
  const SOUND_SLACK_S = 0.1;
  /** Ran dry again within this long: the network needs a longer lead. */
  const SOUND_DRY_MS = 10000;
  /** Longer text is not shared with the phone (characters, as the phone counts them). */
  const MAX_CLIP = 100000;
  /** Ctrl+V waits this long for the browser's paste before the key goes to DeX anyway. */
  const PASTE_WAIT_MS = 300;
  const TOAST_MS = 5000;

  let ws = null;
  /** The phone said why it is over: no reconnecting. */
  let ended = false;
  /** DeX is on this page (the stage shows), also while reconnecting. */
  let inside = false;
  /** DeX is hidden here until the lock code is typed; it goes on on the phone. */
  let lockedNow = false;
  let retries = 0;
  let retryUntil = 0;
  let retryTimer = 0;

  /** The video (see video.js): in the worker, or on this page; null until it is known which. */
  let video = null;
  let videoIn = "";
  let lastKeyAsk = 0;
  let videoW = 0, videoH = 0;

  let pingTimer = 0;
  let lastPong = 0;
  let lastBeat = 0;

  /** Since the last word to the phone about it: the page busy for 50 ms or more, how often and longest. */
  let longTasks = 0, longestTask = 0;
  let statsAt = 0;
  /** The first word says what this browser is, and goes even if all is well. */
  let statsSent = false;

  const keysDown = new Set();
  const held = new Set();
  let pendingMove = null;
  let lastMoveAt = 0;
  let moveTimer = 0;
  let wheel = null;
  let wheelTimer = 0;
  let sizeTimer = 0;

  /** This browser can play the phone's sound; the phone's setting says whether it sends it. */
  const canHear = typeof AudioDecoder !== "undefined" && typeof AudioContext !== "undefined";
  /** The phone said its sound comes (null: not said yet). */
  let soundComes = null;
  let audio = null;
  let audioDecoder = null;
  let playAt = 0;
  let lead = SOUND_LEAD_S;
  let lastDry = 0;

  /** The phone's setting "Shared clipboard". */
  let clipOn = true;
  /** Text the phone copied, not yet on this computer's clipboard (the page had no focus). */
  let pendingClip = null;
  let pendingShared = false;
  /** Ctrl+V pressed, waiting for the browser's paste; its modifiers. */
  let pasteTimer = 0;
  let pasteMods = CTRL;
  /** Files dropped on DeX, waiting their turn; the one going now ({file, n, xhr}). */
  const uploads = [];
  let uploading = null;
  let putCount = 0;
  /** Of the files sent since the queue was last empty: for the word at the end. */
  let batch = null;
  let toastTimer = 0;
  let dropTimer = 0;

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
    const m = Object.assign({ t: "hello", sound: canHear }, windowSize());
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
        clipOn = m.clip !== false;
        if (m.locked) showLock(null);
        else hideLock();
        if (document.hidden) sendView();
        resumeUploads();
        break;
      case "lock":
        showLock(null);
        break;
      case "unlocked":
        hideLock();
        break;
      case "wrongcode":
        showLock(m.left > 0
          ? "Wrong code. " + m.left + (m.left === 1 ? " try" : " tries") + " left."
          : "Wrong code.");
        break;
      case "move":
        ended = true;
        moveTo(m.port, m.token);
        break;
      case "video":
        newVideo(m.w, m.h);
        break;
      case "sound":
        soundComes = !!m.on;
        if (soundComes) wakeSound();
        else resetSound();
        break;
      case "pong":
        lastPong = performance.now();
        break;
      case "clip":
        toClipboard(m.s, !!m.shared);
        break;
      case "clipboard":
        clipOn = !!m.on;
        break;
      case "file":
        download(m.url, m.name, m.size);
        break;
      case "put":
        putAnswer(m);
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
      case "lockout":
        sessionStorage.removeItem(TOKEN);
        doorEnd("Too many wrong lock codes. DeX left this computer: to come back, type the PIN shown on the phone and allow it there.");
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

  /** The phone moved DeX to a new port (it does once a day): this page follows, with the pass it got. */
  function moveTo(port, token) {
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
      doorEnd("The phone moved DeX on a computer. Open the new address shown on the phone.");
      return;
    }
    abandon();
    stopPing();
    if (inside) showNotice("Moving to a new address…");
    const u = new URL(location.href);
    u.port = String(port);
    u.pathname = "/";
    u.search = "";
    u.hash = token || "";
    location.replace(u.href);
  }

  function startPing() {
    stopPing();
    lastPong = lastBeat = performance.now();
    pingTimer = setInterval(beat, PING_MS);
  }

  function stopPing() {
    clearInterval(pingTimer);
    pingTimer = 0;
  }

  /**
   * A ping, every PING_MS. On the video worker's beat as well as this page's timer: a hidden
   * tab's timers can wait a minute, and the phone takes ten seconds without a word for gone.
   */
  function beat() {
    if (!pingTimer) return;
    const now = performance.now();
    if (now - lastBeat < PING_MS - 250) return;
    // This page slept (a frozen tab), not the phone: it gets a fresh chance to answer.
    if (now - lastBeat > 3 * PING_MS) lastPong = now;
    lastBeat = now;
    if (now - lastPong > DEAD_MS) {
      // The socket can take minutes to notice a phone that walked away.
      abandon();
      closed();
      return;
    }
    send({ t: "ping", n: Math.round(now) });
    if (now - statsAt >= STATS_MS && inside && !lockedNow && !document.hidden && video) {
      statsAt = now;
      video.stats();
    }
  }

  /** The tab hidden (or its window covered) or shown: the phone sends no video while no one sees it. */
  function sendView() {
    if (inside) send({ t: "view", on: !document.hidden });
  }

  // ---- The stage ----

  function enterStage() {
    hideNotice();
    if (inside) {
      if (video) video.wantKey();
      return;
    }
    inside = true;
    door.hidden = true;
    stage.hidden = false;
    layout();
    canvas.focus();
    wakeSound();
    if (!history.state || !history.state.fdex) history.pushState({ fdex: 1 }, "");
  }

  function leaveStage() {
    inside = false;
    lockedNow = false;
    $("lock").hidden = true;
    stage.hidden = true;
    hideNotice();
    hideToast();
    hideDrop();
    stopUploads();
    clearTimeout(pasteTimer);
    pasteTimer = 0;
    if (video) video.close();
    resetSound();
    soundComes = null;
    if (audio) audio.suspend().catch(() => {});
    videoW = videoH = 0;
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  }

  // ---- The lock ----

  /** Hides DeX until the lock code is typed; {@code error} says why the last one was not it. */
  function showLock(error) {
    if (!lockedNow) {
      lockedNow = true;
      releaseAll(false);
      hideToast();
      hideDrop();
      clearTimeout(pasteTimer);
      pasteTimer = 0;
      // Nothing of DeX stays on the page, not even its last picture.
      if (video) video.black();
    }
    $("lock").hidden = false;
    $("lock-error").hidden = !error;
    $("lock-error").textContent = error || "";
    code.value = "";
    code.focus();
  }

  function hideLock() {
    if (!lockedNow) return;
    lockedNow = false;
    $("lock").hidden = true;
    code.value = "";
    if (video) video.wantKey();
    canvas.focus();
    resumeUploads();
  }

  code.addEventListener("input", () => {
    code.value = code.value.replace(/\D/g, "").slice(0, 6);
  });

  $("lock-form").addEventListener("submit", (e) => {
    e.preventDefault();
    const digits = code.value.replace(/\D/g, "");
    if (digits.length < 4) {
      showLock("The lock code has 4 to 6 digits.");
      return;
    }
    wakeSound();
    send({ t: "unlock", code: digits });
    code.value = "";
  });

  function showNotice(text) {
    $("notice-text").textContent = text;
    $("notice").hidden = false;
  }

  function hideNotice() {
    $("notice").hidden = true;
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
    // The mouse's back button belongs to DeX; Stop on the phone ends it.
    if (inside) history.pushState({ fdex: 1 }, "");
  });

  /** F11: full screen from the page, so that Esc and the Windows key go to DeX too. */
  function toggleFullScreen() {
    if (document.fullscreenElement) {
      document.exitFullscreen().catch(() => {});
      return;
    }
    document.documentElement.requestFullscreen({ navigationUI: "hide" }).then(() => {
      // Holding Esc leaves full screen.
      if (navigator.keyboard && navigator.keyboard.lock) navigator.keyboard.lock().catch(() => {});
    }).catch(() => {});
  }

  document.addEventListener("fullscreenchange", () => {
    if (!document.fullscreenElement && navigator.keyboard && navigator.keyboard.unlock) navigator.keyboard.unlock();
    canvas.focus();
  });

  // ---- Video ----

  /**
   * Sets the video up: in a worker that draws on the canvas (see video.js), or, in a browser
   * that cannot (or a worker that does not answer), on this page. Frames before then wait for
   * the next key frame.
   */
  function startVideo() {
    const here = () => {
      if (video) return;
      const v = fdexVideo(canvas, askKeyFrame);
      videoIn = "page";
      video = {
        frame: v.frame,
        reset: v.reset,
        wantKey: v.wantKey,
        close: v.close,
        black: v.black,
        stats: () => report(v.takeStats()),
      };
    };
    if (typeof Worker === "undefined" || !canvas.transferControlToOffscreen) {
      here();
      return;
    }
    let w;
    try {
      w = new Worker("video.js");
    } catch (err) {
      console.warn("video worker: " + err);
      here();
      return;
    }
    const wait = setTimeout(() => {
      w.terminate();
      here();
    }, WORKER_WAIT_MS);
    w.onerror = (e) => {
      console.warn("video worker: " + (e.message || e));
      if (video) return;  // the canvas is the worker's: it goes on
      clearTimeout(wait);
      w.terminate();
      here();
    };
    w.onmessage = (e) => {
      const m = e.data;
      switch (m.op) {
        case "ready":
          clearTimeout(wait);
          if (video) break;
          if (!m.ok) {
            here();  // its beat still helps the pings
            break;
          }
          let off;
          try {
            off = canvas.transferControlToOffscreen();
          } catch (err) {
            console.warn("video worker: " + err);
            here();
            break;
          }
          w.postMessage({ op: "canvas", canvas: off }, [off]);
          videoIn = "worker";
          video = {
            frame: (buf) => w.postMessage({ op: "frame", buf }, [buf]),
            reset: () => w.postMessage({ op: "reset" }),
            wantKey: () => w.postMessage({ op: "key" }),
            close: () => w.postMessage({ op: "close" }),
            black: () => w.postMessage({ op: "black" }),
            stats: () => w.postMessage({ op: "stats" }),
          };
          break;
        case "beat":
          beat();
          break;
        case "kf":
          askKeyFrame();
          break;
        case "stats":
          report(m.s);
          break;
        default:
          break;
      }
    };
  }

  function newVideo(w, h) {
    videoW = w;
    videoH = h;
    // A new encoder: set the decoder up again at its first key frame.
    if (video) video.reset();
    layout();
  }

  function frame(buf) {
    if (!inside || buf.byteLength < 10) return;
    if (new Uint8Array(buf, 0, 1)[0] & 2) {
      soundPacket(buf);
      return;
    }
    if (lockedNow || !video) return;
    video.frame(buf);
  }

  function askKeyFrame() {
    const now = performance.now();
    if (now - lastKeyAsk < KEY_FRAME_MS) return;
    lastKeyAsk = now;
    send({ t: "kf" });
  }

  // ---- How the page keeps up, for the phone's log ----

  /** Tasks that kept this page busy 50 ms or more: then the mouse, the keys and (on the page) the video wait. */
  function watchLongTasks() {
    try {
      if (!PerformanceObserver.supportedEntryTypes.includes("longtask")) return;
      new PerformanceObserver((list) => {
        for (const e of list.getEntries()) {
          longTasks++;
          longestTask = Math.max(longestTask, e.duration);
        }
      }).observe({ type: "longtask" });
    } catch (err) {
      // not in this browser
    }
  }

  /**
   * The video's numbers since the last time ({@code s}), with this page's: to the phone's log
   * when something was slow, so that a slow computer shows apart from a slow network.
   */
  function report(s) {
    const tasks = longTasks, longest = longestTask;
    longTasks = 0;
    longestTask = 0;
    if (!s || !inside || lockedNow) return;
    const slow = s.skips > 0 || s.keyWait >= SLOW_KEY_MS || s.drawMax >= SLOW_DRAW_MS || longest >= SLOW_TASK_MS;
    if (statsSent && !slow) return;
    const m = {
      t: "stats", video: videoIn, frames: s.frames, drawn: s.drawn, skips: s.skips, lost: s.lost,
      keyWait: Math.round(s.keyWait), queue: s.queueMax, draw: Math.round(s.drawMax * 10) / 10,
      long: tasks, longest: Math.round(longest),
    };
    if (!statsSent) m.browser = navigator.userAgent;
    statsSent = true;
    send(m);
  }

  // ---- Sound ----

  /** Browsers start sound only after a click or a key on the page: called from those. */
  function wakeSound() {
    if (!canHear || !inside || soundComes === false) return;
    if (!audio) {
      try {
        audio = new AudioContext({ sampleRate: SOUND_RATE, latencyHint: "interactive" });
      } catch (err) {
        console.warn("sound: " + err);
        return;
      }
    }
    if (audio.state === "suspended") audio.resume().catch(() => {});
  }

  function soundPacket(buf) {
    if (!audio || audio.state !== "running") return;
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
    if (!ctx || !inside) {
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
    // ts: when it left, so the phone can tell a drag's moves the Wi-Fi held back.
    const m = { t, x: round(p.x), y: round(p.y), m: mods(e), ts: Math.round(performance.now() * 10) / 10 };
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
    flushClip();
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
    if (!inside || lockedNow || e.isComposing || e.keyCode === 229) return;
    wakeSound();
    flushClip();
    if (e.code === "F11") {
      e.preventDefault();
      if (!e.repeat) toggleFullScreen();
      return;
    }
    const altGr = e.getModifierState && e.getModifierState("AltGraph");
    if (e.code === "KeyV" && e.ctrlKey && !e.altKey && !e.metaKey && !altGr && !e.repeat && pendingClip === null) {
      // Ctrl+V: neither sent nor stopped yet, so that the browser pastes this computer's
      // clipboard (see "paste"); DeX gets the key after it. With the phone's text not here
      // yet, DeX pastes that instead, as a plain key.
      clearTimeout(pasteTimer);
      pasteMods = mods(e);
      pasteTimer = setTimeout(pasteKey, PASTE_WAIT_MS);
      return;
    }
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
    // Shown: the phone starts again from a key frame; the wait for it is timed.
    else if (video && inside) video.wantKey();
    sendView();
  });

  // ---- The clipboard ----

  /** Text copied on the phone (or shared from it): on this computer's clipboard, now or at the next click or key. */
  function toClipboard(text, shared) {
    if (typeof text !== "string" || !text || !inside || lockedNow) return;
    pendingClip = text;
    pendingShared = shared;
    flushClip();
  }

  /** Browsers let a page write the clipboard only while it has the focus, some only right after a click or key. */
  function flushClip() {
    const text = pendingClip;
    if (text === null) return;
    const shared = pendingShared;
    const done = () => {
      if (pendingClip !== text) return;
      pendingClip = null;
      if (shared) showToast("The text from the phone is on this computer's clipboard.");
    };
    const byCommand = () => {
      if (copyByCommand(text)) done();
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, byCommand);
    else byCommand();
  }

  /** The old way, for a browser that refuses the new one: a copy of nothing, with {@code text} put in. */
  function copyByCommand(text) {
    let copied = false;
    const onCopy = (e) => {
      e.clipboardData.setData("text/plain", text);
      e.preventDefault();
      copied = true;
    };
    document.addEventListener("copy", onCopy, true);
    try {
      document.execCommand("copy");
    } catch (err) {
      // not allowed now
    }
    document.removeEventListener("copy", onCopy, true);
    return copied;
  }

  window.addEventListener("focus", flushClip);

  /** Ctrl+V on DeX: this computer's text goes on the phone's clipboard first, its files to Download/F-Dex. */
  document.addEventListener("paste", (e) => {
    if (!pasteTimer) return;  // not Ctrl+V on DeX: the lock code, say
    e.preventDefault();
    clearTimeout(pasteTimer);
    pasteTimer = 0;
    const data = e.clipboardData;
    const text = data ? data.getData("text/plain") : "";
    if (!text) {
      // Files copied in Explorer: saved on the phone, nothing pasted. (An Office copy has a
      // picture of the text too: that one pastes as text.)
      const got = filesOf(data);
      if (got.files.length || got.folders) {
        upload(got.files, got.folders);
        return;
      }
    } else if (clipOn) {
      if (text.length <= MAX_CLIP) send({ t: "clip", s: text });
      else showToast("The text copied is too long to paste in DeX. The phone's own clipboard pastes instead.");
    }
    pasteKey();
  }, true);

  /** The Ctrl+V held back for the browser's paste. */
  function pasteKey() {
    clearTimeout(pasteTimer);
    pasteTimer = 0;
    if (!inside || lockedNow) return;
    send({ t: "key", c: "KeyV", d: true, m: pasteMods });
    send({ t: "key", c: "KeyV", d: false, m: pasteMods });
  }

  // ---- Files ----

  /** A file the phone shares: the browser downloads it at once. */
  function download(url, name, size) {
    if (typeof url !== "string" || !/^\/f\/[0-9a-f]{32}$/.test(url) || !inside || lockedNow) return;
    if (typeof name !== "string" || !name) name = "file";
    const a = document.createElement("a");
    a.href = url;
    a.download = name;
    a.hidden = true;
    document.body.appendChild(a);
    a.click();
    a.remove();
    showToast("Downloading " + name + sizeText(size) + " from the phone.");
  }

  /** The files in a drop or a paste, and how many folders (which cannot go). Only during the event. */
  function filesOf(data) {
    const got = { files: [], folders: 0 };
    if (!data) return got;
    const items = Array.from(data.items || []).filter((i) => i.kind === "file");
    if (!items.length) {
      got.files = Array.from(data.files || []);
      return got;
    }
    for (const item of items) {
      const entry = item.webkitGetAsEntry ? item.webkitGetAsEntry() : null;
      if (entry && entry.isDirectory) {
        got.folders++;
        continue;
      }
      const f = item.getAsFile();
      if (f) got.files.push(f);
    }
    return got;
  }

  /** Sends {@code files} to the phone, one at a time: each asks the phone for a place, then goes there. */
  function upload(files, folders) {
    if (!uploading && !uploads.length) batch = { saved: 0, failed: 0, full: false, folders: 0, last: "", lastFailed: "" };
    batch.folders += folders;
    for (const file of files) uploads.push({ file, n: ++putCount, xhr: null });
    if (!uploading && !uploads.length) batchDone();
    else nextUpload();
  }

  function nextUpload() {
    if (uploading || !uploads.length || !inside || lockedNow || !ws || ws.readyState !== WebSocket.OPEN) return;
    const u = uploads.shift();
    uploading = u;
    send({ t: "put", n: u.n, name: u.file.name, size: u.file.size, type: u.file.type || "" });
    uploadProgress(0);
  }

  /** The phone's answer to "put": where to upload, or why not. */
  function putAnswer(m) {
    const u = uploading;
    if (!u || u.n !== m.n || u.xhr) return;
    if (typeof m.url !== "string" || !/^\/u\/[0-9a-f]{32}$/.test(m.url)) {
      uploaded(u, false, m.error === "full");
      return;
    }
    const xhr = new XMLHttpRequest();
    u.xhr = xhr;
    xhr.open("POST", m.url);
    xhr.setRequestHeader("Content-Type", "application/octet-stream");
    xhr.upload.onprogress = (e) => {
      if (uploading === u && e.lengthComputable && e.total > 0) uploadProgress(e.loaded / e.total);
    };
    xhr.onload = () => uploaded(u, xhr.status === 200, false);
    xhr.onerror = xhr.ontimeout = () => uploaded(u, false, false);
    xhr.send(u.file);
  }

  function uploaded(u, ok, full) {
    if (uploading !== u) return;
    uploading = null;
    if (ok) {
      batch.saved++;
      batch.last = u.file.name;
    } else {
      batch.failed++;
      batch.full = batch.full || full;
      batch.lastFailed = u.file.name;
    }
    if (uploads.length) nextUpload();
    else batchDone();
  }

  function uploadProgress(p) {
    const u = uploading;
    if (!u) return;
    const more = uploads.length ? " (" + uploads.length + " more)" : "";
    showToast("Sending " + u.file.name + " to the phone" + more + "…", p);
  }

  function batchDone() {
    const b = batch;
    if (!b) return;
    const said = [];
    if (b.saved === 1) said.push(b.last + " is on the phone, in Download/F-Dex.");
    else if (b.saved > 1) said.push(b.saved + " files are on the phone, in Download/F-Dex.");
    if (b.failed) {
      said.push((b.failed === 1 ? b.lastFailed : b.failed + " files") + " did not reach the phone"
        + (b.full ? ": there is no room on it." : "."));
    }
    if (b.folders) said.push("Folders cannot go to the phone, only files.");
    showToast(said.join(" "));
  }

  /** The connection is back, or DeX unlocked: a file that was about to go asks again. */
  function resumeUploads() {
    const u = uploading;
    if (u && !u.xhr) {
      uploading = null;
      uploads.unshift(u);
    }
    nextUpload();
  }

  function stopUploads() {
    uploads.length = 0;
    const u = uploading;
    uploading = null;
    batch = null;
    if (u && u.xhr) u.xhr.abort();
  }

  function sizeText(n) {
    if (typeof n !== "number" || !(n >= 0)) return "";
    const units = ["bytes", "KB", "MB", "GB"];
    let v = n, i = 0;
    while (v >= 1024 && i < units.length - 1) {
      v /= 1024;
      i++;
    }
    return " (" + (i === 0 ? v : v < 10 ? v.toFixed(1) : Math.round(v)) + " " + units[i] + ")";
  }

  function carriesFiles(e) {
    return !!e.dataTransfer && Array.from(e.dataTransfer.types || []).includes("Files");
  }

  for (const type of ["dragenter", "dragover"]) {
    window.addEventListener(type, (e) => {
      if (!carriesFiles(e)) return;
      // Never let the browser open a file in this tab: DeX would be gone.
      e.preventDefault();
      const can = inside && !lockedNow;
      e.dataTransfer.dropEffect = can ? "copy" : "none";
      if (can) showDrop();
    });
  }

  window.addEventListener("dragleave", (e) => {
    if (!e.relatedTarget) hideDrop();  // out of the window, or given up
  });

  window.addEventListener("drop", (e) => {
    if (!carriesFiles(e)) return;
    e.preventDefault();
    hideDrop();
    if (!inside || lockedNow) return;
    const got = filesOf(e.dataTransfer);
    upload(got.files, got.folders);
  });

  function showDrop() {
    $("drop").hidden = false;
    // A drag stays over the window with dragover every few hundred ms.
    clearTimeout(dropTimer);
    dropTimer = setTimeout(hideDrop, 1000);
  }

  function hideDrop() {
    clearTimeout(dropTimer);
    dropTimer = 0;
    $("drop").hidden = true;
  }

  /** A word at the bottom: with {@code progress} (0..1), a bar that stays until the next word. */
  function showToast(text, progress) {
    if (!inside || lockedNow) return;
    const bar = $("toast-bar");
    const going = typeof progress === "number";
    $("toast-text").textContent = text;
    bar.hidden = !going;
    if (going) bar.value = progress;
    $("toast").hidden = false;
    clearTimeout(toastTimer);
    toastTimer = going ? 0 : setTimeout(hideToast, TOAST_MS);
  }

  function hideToast() {
    clearTimeout(toastTimer);
    toastTimer = 0;
    $("toast").hidden = true;
  }

  // ---- Start ----

  // Sent here by the phone moving to a new port: the pass comes in the address, and leaves it at once.
  const passed = location.hash.slice(1);
  if (/^[0-9a-f]{48}$/.test(passed)) sessionStorage.setItem(TOKEN, passed);
  if (location.hash) history.replaceState(null, "", location.pathname + location.search);

  if (!window.isSecureContext || typeof VideoDecoder === "undefined") {
    $("no-codecs").hidden = false;
    $("pin-go").disabled = true;
    pin.disabled = true;
  } else {
    startVideo();
    watchLongTasks();
    if (sessionStorage.getItem(TOKEN)) {
      doorWait("Connecting…");
      connect(null);
    } else {
      doorPin(null);
    }
  }
})();
