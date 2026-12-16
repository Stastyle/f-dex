# Release notes

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request.

## v1.05.03

- Android Auto: a swipe scrolls the window in front (or the window you last tapped in), wherever the last tap was; it used to go to the spot last tapped, so after a tap on the taskbar or the desktop it scrolled nothing.
- Android Auto: a quick swipe keeps scrolling a moment and slows down, as on the phone.
- Android Auto: **Stop** is a small power icon in the corner instead of a button over the desktop.
- The car's events (taps, swipes, flings, the screen's size) are also written to `car.log` in the app's files on the phone (Android/data/com.stastyle.fdex/files), to find out what went wrong after a drive.

## v1.05.02

- Android Auto: the desktop size setting now matters in the car. Each size sets how tall the desktop is on the car's screen (Tiny 540 dp, Small 470, Normal 410, Large 360), so Normal is a third bigger than before and Large half again; v1.05.01 came out the same, about Tiny, at every size.
- Android Auto: changing the desktop size on the phone resizes DeX on the car's screen at once, as on the TV.
- Taps in the car reach DeX within a few tens of milliseconds; an icon on the desktop opens on the second tap (the first selects it), which felt like a slow tap. The steps now say so.

## v1.05.01

- New: **DeX in Android Auto**. F-Dex shows up in the car's app list; open it there and the car's screen shows the DeX desktop, at the car screen's own size and density (the desktop size setting applies there too).
- Tap the car's screen to click, double-tap to open. Swipe to scroll (DeX gets it as the mouse wheel at the last spot tapped); if Android Auto does not pass the swipe, tap the arrows button first.
- **Stop** on the car's screen stops DeX. When another app is on the car's screen, DeX keeps running unseen and comes back when F-Dex is opened again. When Android Auto ends, DeX stops if it was started for the car, or goes back to the phone.
- One screen at a time: the car, the TV, a computer and the phone take DeX from one another. The car then says where DeX went, with **Show DeX here**.
- No driving lock: this build is for testing while parked, and does not limit itself while the car moves.
- The phone's main card and notification say when DeX is in the car, and "How it works" has the steps (Android Auto shows apps not from Google Play only with its developer setting "Unknown sources").

## v1.04.02

- The page in the browser shows only what fits the moment: "Type the PIN" only while it asks for one, not next to "Disconnected" or "stopped on the phone".
- The main card says DeX can also be in a computer's browser.

## v1.04.01

- New: **DeX on a computer**. Tap **On a computer** and open the address the card shows in Chrome or Edge on a computer on the same Wi-Fi, or on the phone's hotspot. The browser shows DeX and controls it with the computer's mouse, wheel and keyboard. Nothing to install on the computer.
- Safe by default: off until you tap it, a new 6-digit PIN every time, locked after 5 wrong PINs, and the phone asks **Allow** or **Deny** before a computer gets in. One computer at a time, and only from the phone's own local network (no mobile network, no VPN).
- Encrypted: HTTPS and a secure WebSocket with a certificate the phone makes itself. The browser warns about it the first time; choose Advanced, then Proceed.
- A notification shows while it runs ("Streaming DeX to 192.168.x.x" with **Stop**). It stops by itself when the phone stays locked a long while unused (10 minutes waiting for a computer, 30 minutes with no input).
- DeX takes the browser window's shape and sharpness (up to 2560 x 1600, 60 frames per second) and follows it when the window changes size or goes full screen.
- Low delay: the video is decoded in the browser (WebCodecs); when the network is slower than the picture, F-Dex skips to the newest frame and lowers the bit rate instead of falling behind.
- A reload or a short Wi-Fi drop reconnects by itself within 30 seconds, without the PIN.
- The computer's keyboard types in its own language, Hebrew too, and DeX shortcuts work. **Full screen** also keeps keys such as Esc and Alt+Tab in DeX.

## v1.03.01

- New look, light and dark: a main card that says where DeX runs now and offers the next step (**On this screen**, **On the TV**, **Touchpad**, **Stop casting**), with the last TV's name on its button.
- A short "Set up once" checklist (Shizuku running, F-Dex allowed, DeX button added) that shows only until it is done.
- Settings in one card: desktop size as four choices (Tiny, Small, Normal, Large), sound on the TV, separate DeX on the TV, and the quick-settings buttons, which show whether they are already added.
- The cast picker is a sheet from the bottom: Chromecasts appear as they answer, the last one used is marked, and "Enter an address" stays one tap away.
- The touchpad has a dotted surface that shows where the fingers are, Click and Right click buttons, and DeX's Back, Home and Recents keys. The TV's name is at the top; Stop casting and How it works are under the menu.
- New "How it works" screen.
- Long-press the app icon for DeX, DeX on TV and Touchpad shortcuts.
- To show the TV's name instead of its address, F-Dex now also asks current Chromecasts over HTTPS (port 8443), not only over port 8008.
- The touchpad's keyboard opens and stays open on the phone, and no longer shows up on the TV.
- Hebrew from the touchpad's keyboard: switch the phone keyboard to Hebrew and type on the TV. F-Dex plugs in a virtual Hebrew keyboard for DeX while the phone keyboard is open.
- The app is in English only.

## v1.02.03

- Even lower delay on the TV: a 50 ms playout delay (was 150 ms). 60 frames per second looked smoother but lagged behind the mouse on a Chromecast, so it stays at 30.
- The touchpad now moves DeX's own pointer (through a virtual USB mouse), so the pointer stays above every window, including folders and apps opened on the desktop, and clicks land as a real mouse's. Android's pointer speed setting applies to it.
- The touchpad follows the whole stroke: it no longer stops after a small move until the finger lifts (Android's accessibility input filter took the touch away from it once the pointer moved; F-Dex now reads the touchscreen below that filter while the touchpad is open).
- No more still arrow in the middle of the TV next to a real mouse's pointer.
- The pointer shows on the TV even while Google Messages (or another app with privacy-sensitive content) is open: with DeX on the TV, the sound now comes through Shizuku and the screen capture ends, since Android hides the pointer from any running screen capture.
- **Touchpad** button in the app and in the casting notification.
- New desktop size "Extra compact" (most on screen; on the TV a 2560 x 1440 dp desktop).
- Changing the desktop size while DeX is on the TV applies at once, without casting again.
- The TV pointer keeps the same size at every desktop size.
- For testing stream settings without a new build: `adb shell setprop debug.fdex.cast "fps=60 delay=40"` (also `kbps`, `audio=0`, `log=1`), read when a cast starts.

## v1.02.02

- Casting gives the TV its own DeX desktop at 1920x1080, sharp and full screen, while the phone goes back to its normal screen (like Wireless DeX). If DeX was open on the phone, it moves to the TV.
- The phone becomes a touchpad and keyboard for DeX on the TV: tap the notification. One finger moves and taps, two fingers scroll and right-click, touch and hold drags. A pointer shows on the TV.
- Lower delay between the phone and the TV: low-latency encoder settings and a 150 ms playout delay (was 400 ms).
- New setting "Show DeX on the TV (the phone stays free)"; turned off, or without Shizuku, casting mirrors the phone screen as before.
- New permission: display over other apps, for the pointer on the TV (F-Dex grants it through Shizuku).
- Known limit: the phone keyboard types English letters, digits and symbols only; use the DeX keyboard on the TV for Hebrew.

## v1.02.01

- Cast the phone screen to a Chromecast over the phone's own mobile hotspot (Android's built-in cast needs the hotspot off).
- Finds the Chromecast on the hotspot or Wi-Fi network by itself, remembers it, and offers a picker or a typed address.
- Mirrors the whole screen in 1080p with the phone's sound (optional).
- New "Cast" quick-settings tile, cast controls in the app, and a "Casting to …" notification with Stop.
- With Shizuku, the screen-capture prompt is allowed once so Android stops asking.
- New permissions: internet, screen-capture foreground service, microphone (for playback-sound capture only).

## v1.01.01

- First release: Samsung DeX on the phone's own screen from a quick-settings tile.
- Trusted virtual display created through Shizuku at shell level; DeX runs its desktop on it.
- Full-screen desktop with touch, keys and soft keyboard forwarded; Back goes to DeX.
- DeX keeps running when you leave it; the notification brings it back, Stop ends it.
- On stop, open windows move to the phone screen; DeX restores them on the next start.
- Desktop size setting: Compact, Normal, Large.
- English and Hebrew interface.
- MIT license; CI builds and tests every push on the home server's runner.
- Tested on Galaxy Z Fold 8 Ultra.
