<p align="center"><img src="assets/logo.svg" width="128" alt="F-Dex logo"></p>

# F-Dex

Samsung DeX on the phone's own screen, from one quick-settings button. Built for the Galaxy Z Fold inner screen: tap the DeX tile and the phone shows the same DeX desktop it shows on an external monitor, with freeform windows, a taskbar and the keyboard.

F-Dex also casts to a Chromecast over the phone's own mobile hotspot, where Android's built-in screen cast refuses to work. The TV gets its own full-HD DeX desktop and the phone stays a phone, like Samsung's Wireless DeX.

F-Dex does not reimplement DeX. One UI already ships the DeX desktop; F-Dex only gives it a screen to run on.

| | |
|---|---|
| Package | `com.stastyle.fdex` |
| Min Android | 14 (API 34), Samsung One UI with DeX |
| Permissions | Notifications, foreground service, internet, screen capture, microphone (only to capture the phone's sound for casting), display over other apps (the pointer on the TV, granted through Shizuku); Shizuku for the shell-level parts |
| Entry point | Quick-settings tiles "DeX" and "Cast", or the F-Dex app |
| Logcat tag | `FDex` |

## Requirements

- A Samsung phone with DeX (tested on Galaxy Z Fold 8 Ultra).
- [Shizuku](https://shizuku.rikka.app/) running (wireless debugging start is enough). F-Dex asks for Shizuku permission once.

## Usage

1. Start Shizuku and allow F-Dex in it (the F-Dex app has a button for this).
2. Tap **Add the DeX button to quick settings**, then tap the **DeX** tile.
3. The first time, Android asks which app shows the desktop: pick **One UI Home**, then **Always**. It does not ask again.
4. Swipe home to use the phone; DeX keeps running in the background. Tap the notification to go back.
5. To end DeX, tap the tile again or **Stop** in the notification. Open windows move to the phone screen and come back the next time DeX starts.

The F-Dex app also sets the desktop size (Compact, Normal, Large).

### Casting to a Chromecast over the hotspot

1. Turn on the phone's mobile hotspot and connect the Chromecast to it (or have both on the same Wi-Fi).
2. Tap **Cast the screen** in the app, or add the **Cast** tile with **Add the Cast button to quick settings**.
3. F-Dex finds the Chromecast on the hotspot or Wi-Fi network and connects. If it finds several, it asks which one; if it finds none, you can search again or type the TV's address.
4. Android asks to allow screen capture: choose **Entire screen**. With Shizuku running, F-Dex allows this once through Shizuku so Android stops asking.
5. The TV shows its own DeX desktop at 1920x1080, and the phone goes back to its normal screen. If DeX was open on the phone, it moves to the TV.
6. To control DeX on the TV, tap the notification: the phone becomes a touchpad and keyboard (see below).
7. **Play the sound on the TV** sends the phone's media sound too (Android asks for the microphone permission for this; only playback is captured, never the microphone).
8. To end casting, tap the tile again, **Stop casting** in the app or the touchpad, or **Stop** in the notification. If casting started DeX, DeX ends with it and its windows move to the phone screen.

F-Dex remembers the last Chromecast and connects to it directly the next time. **Cast to another device…** searches again.

Without Shizuku, or with **Show DeX on the TV** turned off, the TV mirrors the phone's screen instead.

The touchpad:

- One finger moves the pointer; a tap clicks; a faster swipe moves further.
- Two fingers: a tap is a right click, a drag scrolls.
- Touch and hold, then move, to drag (a short vibration marks the start).
- **Back** sends Back to DeX; **Keyboard** opens the phone's keyboard, which types into DeX.

## How it works

- **FdexDisplayService** runs in the Shizuku shell process (`ShellContext` gives it a shell-identity context). It creates a trusted public virtual display with touch support and its own display group. DeX treats that display like an external monitor and starts its desktop (`SecondaryLauncher`) there.
- **DexActivity** shows the display full screen in a `SurfaceView` and forwards touch, keys and the soft keyboard to it. Leaving the activity detaches the surface; the display and its windows stay alive.
- **FdexService** is the foreground service that owns the session and the "DeX is running" notification with its Stop action.
- **FdexTileService** is the quick-settings tile; **DexController** handles start, stop, resize when the fold changes size, and surface hand-over.
- **ShizukuLink** binds the shell-side service through Shizuku's user service API (`IFdexDisplay.aidl`).

Casting:

- **CastActivity** finds the Chromecast (**CastDiscovery** probes port 8009 on every hotspot and Wi-Fi /24, so it works where mDNS discovery does not) and asks for screen capture.
- **CastService** is the mediaProjection foreground service with the "Casting to …" notification; **CastController** runs the session.
- **CastChannel** / **CastProto** speak the Cast V2 control protocol over TLS: launch the mirroring receiver, then OFFER/ANSWER over the webrtc namespace.
- **VideoCapture** (H.264, VP8 fallback, 1920x1080 30 fps) and **AudioCapture** (Opus, playback capture) feed **RtpSender**, which encrypts frames with AES-128-CTR and handles the receiver's RTCP feedback (key-frame requests, ACKs and resends).
- DeX on the TV: **DexController** points the DeX display straight at the video encoder's input surface, resized to 1920x1080 at TV density, so the TV gets a native desktop rather than a scaled copy of the phone. Screen capture is still used for the sound, and for mirroring when DeX cannot go to the TV.
- **TouchpadActivity** turns phone touches into mouse events for the DeX display; **TvPointer** injects them and draws the pointer as a small overlay window on that display, since injected mouse events show no pointer of their own.
- Latency: the encoder runs in low-latency mode (no B-frames, one frame in flight, repeats the last frame so a still screen keeps flowing) and the receiver is asked for a 150 ms playout delay instead of Chrome's 400 ms.

Everything stays at the shell/ADB permission level: no root, no system app, no SELinux changes.

## Limitations

- Shizuku must be running. After a reboot, start it again before using the tile.
- Not yet tested: folding the phone while DeX is open, and a physical keyboard or mouse.
- Casting is a fixed 1920x1080. When the TV mirrors the phone (no Shizuku, or DeX on the TV turned off), the phone screen is letterboxed. Apps that block screen capture (some video apps) show black.
- The phone keyboard types only what a US keyboard can (English letters, digits, symbols). For Hebrew, use the DeX keyboard on the TV.

## Hebrew / עברית

F-Dex מפעיל את שולחן העבודה של Samsung DeX על המסך הפנימי של הטלפון בלחיצה על כפתור בהגדרות המהירות, כמו בטאבלטים של סמסונג. נדרש Shizuku פועל. בפעם הראשונה בוחרים "One UI Home" ואז "תמיד". כדי לסגור, לוחצים שוב על הכפתור או על "עצור" בהתראה.

שידור מסך ל-Chromecast: מחברים את ה-Chromecast לנקודה החמה של הטלפון ולוחצים "שדר את המסך" באפליקציה או בכפתור "שידור" בהגדרות המהירות. F-Dex מוצא את ה-Chromecast בנקודה החמה ומשדר אליו, גם כשהשידור המובנה של אנדרואיד דורש לכבות את הנקודה החמה. הטלוויזיה מקבלת שולחן עבודה DeX משלה ב-Full HD, והטלפון נשאר טלפון רגיל (כמו Wireless DeX). הקשה על ההתראה הופכת את הטלפון למשטח מגע ומקלדת. הקלדה בעברית נעשית במקלדת של DeX בטלוויזיה.

## Build

```
./gradlew testReleaseUnitTest assembleRelease
```

Release signing reads `keystore.properties` (see `keystore.properties.example`); the file is not committed. Without it the release APK is left unsigned.

CI (`.github/workflows/ci.yml`) runs the unit tests and an unsigned release build on every push, on the self-hosted runner on the home server. Signed release APKs are built on the owner's PC and attached to GitHub Releases, where Stas App Hub picks them up.

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request. See [RELEASE_NOTES.md](RELEASE_NOTES.md).

## License

[MIT](LICENSE)
