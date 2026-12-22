<p align="center"><img src="assets/logo.svg" width="128" alt="F-Dex logo"></p>

# F-Dex

Samsung DeX on the phone's own screen, from one quick-settings button. Built for the Galaxy Z Fold inner screen: tap the DeX tile and the phone shows the same DeX desktop it shows on an external monitor, with freeform windows, a taskbar and the keyboard.

F-Dex also casts to a Chromecast over the phone's own mobile hotspot, where Android's built-in screen cast refuses to work. The TV gets its own full-HD DeX desktop and the phone stays a phone, like Samsung's Wireless DeX.

And F-Dex shows DeX in a computer's browser on the same network, controlled with the computer's mouse and keyboard, with nothing to install on the computer. In the car, F-Dex shows DeX on the Android Auto screen.

F-Dex does not reimplement DeX. One UI already ships the DeX desktop; F-Dex only gives it a screen to run on.

| | |
|---|---|
| Package | `com.stastyle.fdex` |
| Min Android | 14 (API 34), Samsung One UI with DeX |
| Permissions | Notifications, foreground service, internet, install apps (its own updates from GitHub; Android asks first), screen capture, microphone (only to capture the phone's sound for casting), display over other apps (the touchpad's own pointer on the TV, only where DeX cannot draw it; granted through Shizuku), wake lock (keeps the CPU and Wi-Fi awake while DeX is on a computer), Android Auto navigation templates and car screen surface (DeX on the car's screen); Shizuku for the shell-level parts |
| Entry point | The F-Dex app, its launcher shortcuts, the quick-settings tiles "DeX" and "Cast", or F-Dex in Android Auto |
| Logcat tag | `FDex` |

## Requirements

- A Samsung phone with DeX (tested on Galaxy Z Fold 8 Ultra).
- [Shizuku](https://shizuku.rikka.app/) running (wireless debugging start is enough). F-Dex asks for Shizuku permission once.

## Usage

1. Open F-Dex. Until Shizuku is ready, a **Set up once** card lists what is left: start Shizuku (**Open**, or **Get** if it is not installed), **Allow** F-Dex in it, and **Add** the DeX button to quick settings.
2. Tap **Start on this screen** (or the **DeX** tile). On the open Fold, **This screen** is ticked on the left and **Start on this screen** is on the right.
3. The first time, Android asks which app shows the desktop: pick **One UI Home**, then **Always**. It does not ask again.
4. Swipe home to use the phone; DeX keeps running in the background. Tap the notification, or **Back to DeX** in the app, to go back. While DeX runs, the app shows the session: where it is, for how long, and its display, resolution, desktop size and sound, each marked as a setting or as measured now.
5. To end DeX, tap **End session**, the tile, or **Stop** in the notification. Open windows move to the phone screen and come back the next time DeX starts.

Each place has its own page with its settings: **This screen** the desktop size (Tiny, Small, Normal, Large; a new size applies at once, also on the TV, in the car and on a computer; folded, it is in **Settings**), **TV** the receiver, a separate desktop, the TV audio and the resolution, **Computer** the resolution, audio, shared clipboard, lock code and idle timeout, and **Other devices** the resolution in the car. The resolution is set on its own for each (Automatic, 720p, 900p, 1080p, 1440p or 2160p: more lines fit more on the screen, with smaller text and icons; the picture keeps the screen's own pixels, so it stays sharp, and the desktop size zooms on top). The gear opens **Settings**: it adds the **DeX** and **Cast** buttons to quick settings and shows whether they are there, and has **Updates**, **How it works** (it explains it all in the app) and the version. Folded, the app shows one of these at a time; open, two panes: the places on the left and the page of the one ticked on the right.

Long-press the F-Dex icon for shortcuts: **DeX**, **DeX on TV** and **Touchpad**.

### Updates

F-Dex looks for a newer release on GitHub when it opens, at most every 12 hours; **Updates** in Settings shows when it last looked and checks now. When there is one, a card at the top offers **Update**, **What's new** and **Later**. **Update** downloads the APK, checks it (GitHub's SHA-256, the package, a higher version, the same signing key), and hands it to Android's installer, which asks before installing it (Play Protect may also offer to scan it first). The first time, Android asks to allow F-Dex to install apps. Stas App Hub keeps working as well.

Android Auto lists only apps that Android records as installed by the Play Store. F-Dex's updates keep that mark. After an install from GitHub or a store app, **Other devices** shows **Android Auto**: **Install again** reinstalls the same version marked as from Play, and Android Auto lists F-Dex.

### Casting to a Chromecast over the hotspot

1. Turn on the phone's mobile hotspot and connect the Chromecast to it (or have both on the same Wi-Fi).
2. Tap **TV** in the app. **Receiver** shows the Chromecast chosen last and whether it answers; **Start on TV** is enabled once it is ready (the **Cast** tile starts at once). With DeX open on the phone, **Show it on the TV** moves it there.
3. F-Dex connects straight to the last Chromecast if it is there. Tap **Receiver** to choose another: a sheet lists the Chromecasts as they answer, the last one used marked; tap one. If none answers, **Search again** or **Enter an address**. **Another device…** always opens the list.
4. Android asks to allow screen capture: choose **Entire screen**. With Shizuku running, F-Dex allows this once through Shizuku so Android stops asking.
5. The TV shows its own DeX desktop at 1920x1080, and the phone goes back to its normal screen.
6. To control DeX on the TV, tap **Touchpad** in the app or in the notification: the phone becomes a touchpad and keyboard (see below).
7. **TV audio** sends the phone's media sound too (Android asks for the microphone permission for this; only playback is captured, never the microphone).
8. To end casting, tap **End session** in the app or the touchpad's menu, the tile, or **Stop** in the notification. If casting started DeX, DeX ends with it and its windows move to the phone screen.

Without Shizuku, or with **Separate desktop** turned off, the TV mirrors the phone's screen instead.

The touchpad:

- One finger moves DeX's own pointer, which stays above every window; a tap clicks; a faster swipe moves further (Android's pointer speed setting applies).
- Two fingers: a tap is a right click, a drag scrolls.
- Touch and hold, then move, to drag (a short vibration marks the start).
- **Click** and **Right click** buttons under the pad; **Back**, **Home** and **Recents** work like DeX's own buttons; **Keyboard** opens the phone's keyboard, which types into DeX in English or Hebrew.

### DeX on a computer

1. Have the computer on the same network as the phone: the same Wi-Fi, or the phone's hotspot.
2. Tap **Computer** in the app, then **Start on computer**. The app shows an address (such as `https://192.168.1.20:47213`) and a 6-digit PIN. The PIN shows only in the app, not in the notification.
3. Open the address in Chrome or Edge on the computer. The first time, the browser warns about the phone's certificate: choose **Advanced**, then **Proceed**.
4. Type the PIN, then tap **Allow** on the phone.
5. DeX fills the browser window, with nothing on top of it. Mouse, wheel and keyboard work as on a DeX monitor; the keyboard types in the computer's language, Hebrew too. **F11** shows it full screen and also keeps keys such as Esc and Alt+Tab in DeX.
6. The phone's sound (music, videos, games) plays on the computer, and the phone stays silent. Turn off **Computer audio** on the Computer page to keep the sound on the phone. Browsers start sound only after a click or a key on the page.
7. Files: drag files from the computer onto DeX (or copy them and press Ctrl+V in DeX) to save them on the phone, in Download/F-Dex. To send files from the phone, share them to **Send to computer**: the computer's browser downloads them at once.
8. **Shared clipboard** (on the Computer page, on by default): text copied in DeX pastes on the computer, and text copied on the computer pastes in DeX with Ctrl+V. Not while the computer is locked, and never a password.
9. To end it, tap **End session** on the phone, or **Stop** in the notification.
10. Optional: **Lock code** on the Computer page (4 to 6 digits). Once the computer is left alone for the minutes set in **Idle timeout** (5 by default), its browser hides DeX until the code is typed there; DeX and its sound go on meanwhile. Five wrong codes end DeX on that computer, and it needs a new PIN and your **Allow** to come back.

Safety: it is off until you start it; it listens on a random five-digit port, a new one on every start and once a day (a computer showing DeX follows it by itself, at a moment it is left alone); the PIN is new every time, shows only in the app, and five wrong ones lock it; the phone asks before a computer gets in; one computer at a time, only from the phone's own Wi-Fi or hotspot subnet; everything is encrypted (TLS); and it stops by itself when the phone stays locked a long while unused. A reload or a short drop reconnects by itself, without the PIN, for 30 seconds.

### DeX in Android Auto

1. Android Auto shows apps that do not come from Google Play only with its developer setting: in Android Auto's settings, tap the version 10 times, then in the menu's **Developer settings** turn on **Unknown sources**.
2. Connect the phone to the car and open **F-Dex** in the car's app list. DeX starts and fills the car's screen. The desktop size setting on the phone sets how big it looks there (Normal is bigger than Android Auto's own density, which looks tiny from the driver's seat), and **Resolution in the car** (on **Other devices**) how much fits: 1080p, for one, fits about 1.7 times as much as Automatic on a 645-line car screen.
3. Tap to click, swipe to scroll. A swipe scrolls the window in front, or the window you last tapped in, and a quick swipe keeps going a moment. An icon on the taskbar or in the apps list opens with one tap; an icon on the desktop takes a double tap (or a second tap: the first selects it). If a swipe does nothing, tap the arrows button on the right first.
4. DeX fills the car's screen, and nothing shows over it: Android Auto insists on two buttons at the right, one at the top and the arrows one at the bottom (it wants that before it passes on swipes), and both are clear, with no icon. For a few seconds after a touch, while Android Auto keeps them there, a tap on those two spots does not reach DeX; if a swipe does nothing, tap the bottom right corner first. To stop DeX, tap **Stop** on the phone, in F-Dex or its notification. Another app on the car's screen leaves DeX running unseen; open F-Dex again to see it.

This is for testing while parked: F-Dex does not limit itself while the car moves, so do not use it while driving.

## How it works

- **FdexDisplayService** runs in the Shizuku shell process (`ShellContext` gives it a shell-identity context). It creates a trusted public virtual display with touch support and its own display group. DeX treats that display like an external monitor and starts its desktop (`SecondaryLauncher`) there.
- **DexActivity** shows the display full screen in a `SurfaceView` and forwards touch, keys and the soft keyboard to it. Leaving the activity detaches the surface; the display and its windows stay alive.
- **FdexService** is the foreground service that owns the session and the "DeX is running" notification with its Stop action.
- **FdexTileService** is the quick-settings tile; **DexController** handles start, stop, resize when the fold changes size, and surface hand-over.
- **ShizukuLink** binds the shell-side service through Shizuku's user service API (`IFdexDisplay.aidl`).

Casting:

- **CastActivity** is the cast sheet: it finds the Chromecast (**CastDiscovery** probes port 8009 on every hotspot and Wi-Fi /24, so it works where mDNS discovery does not, then reads each device's name from its local API on port 8443, or 8008 on older devices) and asks for screen capture.
- **CastService** is the mediaProjection foreground service with the "Casting to …" notification; **CastController** runs the session.
- **CastChannel** / **CastProto** speak the Cast V2 control protocol over TLS: launch the mirroring receiver, then OFFER/ANSWER over the webrtc namespace.
- **VideoCapture** (H.264, VP8 fallback, 1920x1080 30 fps) and **AudioCapture** (Opus, playback capture) feed **RtpSender**, which encrypts frames with AES-128-CTR and handles the receiver's RTCP feedback (key-frame requests, ACKs and resends).
- DeX on the TV: **DexController** points the DeX display straight at the video encoder's input surface, resized to 1920x1080 at TV density, so the TV gets a native desktop rather than a scaled copy of the phone. The sound then comes from the shell-side service (**ShellSound**: an audio policy that copies media playback to a recorder while the phone keeps playing it, as scrcpy does), and the screen capture ends: while any screen capture runs, Android hides the pointer whenever an app with privacy-sensitive content (for example Google Messages) is open. Screen capture is still used for mirroring when DeX cannot go to the TV, and for the sound if the service cannot capture it.
- **TouchpadActivity** turns phone touches into mouse moves, clicks and scrolls; **TvPointer** sends them to **VirtualMouse**, a USB mouse that the shell-side service plugs in through the kernel's uhid driver (`/dev/uhid`, which the shell user may open) and ties to the DeX display. DeX then draws its own pointer above every window and takes the clicks as a real mouse's. While the touchpad is in front, the service also reads the phone's touchscreen for it (**TouchScreen**, from `/dev/input`, which the shell user may read): when an accessibility service filters input, Android's filter lets one input device stream at a time, so once the virtual mouse moved it cancelled the finger's touch and the touchpad stopped after the first move. Read below that filter, the whole stroke reaches the touchpad. Where uhid is refused, TvPointer injects mouse events instead and draws its own arrow as an overlay window, shown only while the touchpad is in use. Typing goes the same way: letters a US keyboard has are injected as key presses, and the rest (Hebrew) is typed on **VirtualKeyboard**, a USB keyboard with the Hebrew country code that the service plugs in while the phone's keyboard is open. Its input-device descriptor is known before it exists, so it is tied to the DeX display before it is plugged in and never reaches the phone's screen; Android gives it the Hebrew layout, and TvPointer reads that layout to turn each character into key presses. A real mouse or keyboard on the phone works on the TV directly.
- Latency: the encoder runs in low-latency mode (no B-frames, one frame in flight, repeats the last frame so a still screen keeps flowing) and the receiver is asked for a 50 ms playout delay instead of Chrome's 400 ms.
- Tuning without a new build (**CastTuning**): `adb shell setprop debug.fdex.cast "fps=60 delay=40 kbps=8000 audio=0 log=1"`, read when a cast starts; anything not given keeps its default, `""` resets. The stats line in `adb logcat -s FDex` then shows the capture gaps (`gap=min/avg/max`) and, with `log=1`, the receiver's playout events.

DeX on a computer:

- **PcController** owns the feature's state (off, waiting, asking, on) and its rules; **PcService** is its foreground service with the notification and **Stop**, holds the Wi-Fi awake, and stops the server when the phone stays locked unused; **PcAllowActivity** asks "Allow … to control DeX?".
- **PcServer** is a small HTTPS server in plain Java on a random port from 10000 to 65535 (**PcHttp** for the requests, **WebSocket** for RFC 6455 framing). **PcPort** picks the port, new on every start; once a day **PcController** opens the server on a new one and sends the computer showing DeX there with a new token. It answers only private addresses in the phone's own Wi-Fi, hotspot or USB subnet (**PcAccess**), and sends plain HTTP on to HTTPS. **PcCert** makes the phone's own EC P-256 key and self-signed certificate once and keeps it, so the browser's "proceed" holds from one session to the next.
- **PcGate** holds the one-time PIN, the lockout after 5 wrong tries, and the tokens that let an allowed computer come back after a drop.
- **PcLock** keeps the lock code (only a salted SHA-256 of it) and its minutes. **PcSession** locks a computer left alone that long: it sends no frames and takes no input but the code until the right one comes, and ends after 5 wrong ones.
- **PcSession** points the DeX display at a video encoder (the same low-latency H.264 settings as casting) at the browser window's size from **PcView**, sends the frames over the WebSocket through **PcLink** and **PcQueue** (late frames are dropped up to the next key frame, so the picture never lags behind), and lowers or raises the bit rate with **PcRate**. The phone's sound goes the same way as Opus (48 kHz stereo, 20 ms packets): **ShellSound** captures media playback in the shell-side service and routes it away from the speaker, so the phone is silent while the computer plays it; sound packets are small and go on even while video frames are dropped. The page's mouse and wheel go to **TvPointer** (the virtual USB mouse), keys go through **PcKeys** (the browser's physical key codes to Android key codes, so DeX shortcuts work), and typed characters as text (so Hebrew works).
- Files go by **PcTransfers** tickets: an unguessable one-time link the page gets over the WebSocket, only for that computer's address and only for a few minutes. **PcSendActivity** is "Send to computer" in the share sheet (enabled only while a computer shows DeX); the page's browser downloads the file from `GET /f/<ticket>`. A file dropped on the page is uploaded to `POST /u/<ticket>` and **PcInbox** saves it through MediaStore in Download/F-Dex, after checking there is room. **ShellClipboard**, in the shell-side service, watches the phone's clipboard and sets it, as the shell; it skips clips marked sensitive and its own.
- The page (`assets/pc`) decodes the H.264 with WebCodecs and draws it on a canvas, and plays the sound with WebCodecs' AudioDecoder and Web Audio a little behind its arrival (longer after a network pause), with no outside library. It keeps the computer's own cursor, sends input as small JSON messages, and reconnects by itself.

DeX in Android Auto:

- **CarService** is a Car App Library service in the navigation category, the only kind of Android Auto app that draws its own picture; it answers only Android Auto itself (Google's signed hosts).
- **CarScreen** points the DeX display at the map surface Android Auto gives it, at the car screen's size and a density from **Density**, scaled by **Resolution** (each kind of screen keeps its own: DeX lays out for that many lines by its density, at the screen's own pixels). While DeX shows, the template's two buttons (the action strip's one, as Android Auto itself crashes on a navigation template without an action strip, and Pan) are clear: a transparent background and an empty icon. Android Auto hands a navigation app gestures it has already made out, not touches; **CarGestures** turns them back into DeX input: a tap becomes a touch there, a swipe the mouse wheel over the window in front (the service reads the app windows on the display), a fling a wheel that slows down, and the zoom step of a double tap two quick touches. **CarLog** keeps what happened in `car.log` in the app's files.
- When the surface goes (another app on the car's screen), **DexController** keeps the display alive with no surface, and gives it the new one when F-Dex comes back.

Updates:

- **Updater** reads the newest release from GitHub's API (`releases/latest`), keeps it, and offers it when its tag (`v1.xx.yy`) is a higher version code than the app's. It downloads the APK to the app's cache, checks the SHA-256 GitHub lists for it, the package name, the version and the signing key, and hands it to Android's installer screen (`ACTION_INSTALL_PACKAGE`, the file lent through **UpdateFiles**) with `com.android.vending` as the installer to record. Android keeps that name because F-Dex does not hold `INSTALL_PACKAGES`, and Android Auto lists only apps installed by Play and not by the shell; so neither a `PackageInstaller` session of F-Dex's own nor Shizuku. **MainActivity** shows the screen and gets its result. The same path reinstalls the running APK for **Android Auto** on **Other devices**.

Everything stays at the shell/ADB permission level: no root, no system app, no SELinux changes.

## Limitations

- Shizuku must be running. After a reboot, start it again before using the tile.
- Not yet tested: folding the phone while DeX is open, and a physical keyboard or mouse.
- Casting is a fixed 1920x1080. When the TV mirrors the phone (no Shizuku, or DeX on the TV turned off), the phone screen is letterboxed. Apps that block screen capture (some video apps) show black.
- The phone keyboard types English and Hebrew letters, digits and symbols, but not emoji.
- DeX on a computer needs a browser with WebCodecs over HTTPS (Chrome or Edge; Firefox and Safari are not tested), and the computer on the phone's own Wi-Fi or hotspot subnet. The browser warns about the phone's certificate the first time.
- DeX in Android Auto: Android Auto passes only taps, swipes and zoom steps, so there is no long press, right click or drag there, and the keyboard opens on the phone. It has no driving lock; it is for testing while parked.
- If the shell-side service cannot capture the sound, F-Dex keeps the screen capture for it, and the pointer then does not show on the TV while an app with privacy-sensitive content (for example Google Messages) is open on the DeX desktop. It still moves and clicks; minimise or close that app to see it again.

## Build

```
./gradlew testReleaseUnitTest assembleRelease
```

Release signing reads `keystore.properties` (see `keystore.properties.example`); the file is not committed. Without it the release APK is left unsigned.

CI (`.github/workflows/ci.yml`) runs the unit tests and an unsigned release build on every push, on the self-hosted runner on the home server. Signed release APKs are built on the owner's PC and attached to GitHub Releases, where Stas App Hub picks them up.

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request. See [RELEASE_NOTES.md](RELEASE_NOTES.md).

## License

[MIT](LICENSE)
