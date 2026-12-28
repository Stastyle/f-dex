# Release notes

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request.

## v1.11.09

- Computer: no more stops of a second or more in a drag or an animation. When a few frames came at once (a busy Wi-Fi or computer), the page threw them away and waited for the next full picture; now it draws them in a moment, and waits only when it is half a second behind.
- Computer: pc.log tells how many frames waited for a full picture and the longest wait, and the phone's log how soon its encoder answers.

## v1.11.08

- Settings: **Default screen** picks the screen F-Dex opens on: This screen, TV or Computer. On the open Fold it is ticked with its page beside; folded, its page opens (back goes home).

## v1.11.07

- Computer: smoother DeX in the browser. The page decodes and draws the video off its main thread, so the mouse, keys and animations no longer wait for the picture.
- Computer: DeX no longer drops and reconnects while its browser tab is in the background, minimized or covered by another window. Chrome slows a hidden tab's timers (to once a minute after five minutes), which used to look like a lost connection; the page now keeps in touch from its video thread, and while it is hidden the phone sends no video (the sound goes on) and waits longer before giving up. The picture comes back at once when the tab is shown.
- Computer: the page tells the phone how it keeps up (frames drawn and skipped, its slowest drawing, long pauses, the browser), and pc.log notes it, so a slow computer can be told from a slow network.

## v1.11.06

- Computer: typing works whatever language the phone's keyboard is in. When the computer types in another language (Hebrew or English), F-Dex switches the phone's keyboard to it, and gives the phone its own language back when the computer leaves.

## v1.11.05

- TV, Computer and This screen: **Start** sits right under the drawing.
- The explanations (How to connect, How it works, How to start) are folded into a card at the bottom of the page; tap it to read them.
- The Computer page no longer has the Connection details card; the address and PIN show on the session screen.

## v1.11.04

- A new look: midnight navy with cyan actions, outline icons, large touch targets, and every control read out by TalkBack.
- Home: **Start on this screen**, and **Use another screen** with **TV**, **Computer** and **Other devices**. Each opens its own page with its settings and its own Start. The gear opens Settings (quick settings buttons, updates, How it works, the version); folded, the desktop size is there too.
- On the open Fold, two panes: the places on the left (the one picked is ticked) and its page on the right, with the desktop size and a drawing of it on **This screen**. The place picked stays through folding and turning.
- TV page: the receiver chosen last and whether it answers (tap it to choose another), Separate desktop, TV audio, Resolution (Automatic shows as Auto · 1080p), and what a separate desktop and a mirror are. **Start on TV** waits until the receiver answers.
- Computer page: the steps, the phone's network and address, the address and PIN while it waits, resolution, audio, shared clipboard, lock code and idle timeout.
- Other devices: the resolution in the car, and Android Auto's **Install again**.
- The session screen: Connecting with **Cancel**, and Connected only once it is; where DeX is, for how long, and its display, resolution, desktop, stream, audio and size, each marked as a setting, measured, or fixed. **Session settings** and **End session**. A failure offers **Try again** (or **Reconnect**) and **Choose another screen**. A second tap on a start does not start it twice.

## v1.11.03

- Files from the phone to a computer showing DeX: share them to **Send to computer** (in the share sheet only while a computer shows DeX), and the computer's browser downloads them at once. Shared text goes on the computer's clipboard.
- Files from the computer to the phone: drag them from the computer onto DeX in the browser, or copy them there and press Ctrl+V in DeX. They are saved on the phone in Download/F-Dex, with a notification that opens them.
- Shared clipboard, in Settings (on by default): text copied in DeX (or anywhere on the phone) can be pasted on the computer, and text copied on the computer pastes in DeX with Ctrl+V. Not while the computer is locked, and never a password or other text an app marks as sensitive.

## v1.11.02

- DeX on a computer listens on a random five-digit port, a new one every time it starts, so its address is not the same from day to day. Once a day it moves to a new port too, at a moment the computer is left alone: a computer showing DeX follows it by itself and goes on (its browser leaves full screen, and its sound waits for a click).
- The PIN no longer shows in the notification, only in the app.
- Lock code on a computer, in Settings: 4 to 6 digits. Once the computer is left alone for the minutes set in Lock after (5 by default), its browser hides DeX and asks for the code; DeX and its sound go on meanwhile. Five wrong codes end DeX on that computer, and it needs a new PIN and Allow on the phone to come back. A computer that comes back on its own after DeX left it starts locked too.

## v1.11.01

- A new desktop size or resolution no longer leaves DeX with only the wallpaper, without icons or widgets, every other time. Samsung's DeX launcher starts again for each change and every other time drops its desktop; F-Dex now notices that in the launcher's log within a second or two and brings the desktop back (it sets the density one dpi off, which nobody can see). On the TV, in the car and on a computer.

## v1.10.07

- Resolution in Settings, separately for a computer, the TV and the car, picked from a menu: Automatic, 720p, 900p, 1080p, 1440p or 2160p. More lines fit more on the screen, with smaller text, icons and widgets; fewer make them bigger. DeX still draws at the screen's own pixels, so it stays sharp, and the desktop size setting zooms on top. A change applies at once.

## v1.10.06

- DeX in the car fills the whole screen again: the black column at the right is gone. Android Auto's two buttons (at the top right, and the arrows one at the bottom right) are clear now, so nothing shows over DeX. For a few seconds after a touch a tap on those two spots does not reach DeX; if a swipe does nothing, tap the bottom right corner.

## v1.10.05

- DeX in the car opens again: v1.10.04 sent Android Auto no top button at all, and Android Auto crashed on it. The button it insists on is back, but blank: black, with no icon, in the black column at the right of DeX. Only the arrows button shows there.

## v1.10.04

- DeX in the car: the F-Dex icon in the top right corner is gone too. While DeX shows, the car's screen has no buttons over it at all; only Android Auto's arrows button, which swipes need, stays in the narrow black column at the right.

## v1.10.03

- DeX in the car: the power button in the top right corner is gone, so nothing covers DeX any more. Android Auto insists on at least one button there, and on the pan button for swipes; they now stay in a narrow black column at the right of the car's screen, and DeX takes the rest. The button there is F-Dex's icon: a tap on it says where Stop is.
- To stop DeX in the car, tap **Stop** on the phone, in F-Dex or its notification.

## v1.10.02

- DeX on a computer: the bar at the top of the browser page is gone, so nothing covers DeX any more (it sat over the windows' minimize, maximize and close buttons). DeX now fills the whole page.
- To end DeX on a computer, tap **Stop** on the phone (card or notification). Closing the browser tab ends it too, after half a minute.
- New in Settings: **Sound on the computer**. On (the default), the phone's sound plays in the computer's browser and the phone stays silent; off, the sound stays on the phone. It applies at once, also while the computer is connected.
- **F11** in the browser shows DeX full screen, and keeps keys such as Esc and Alt+Tab in DeX; F11 again leaves full screen.
- The phone now notes how each drag (moving a window or selecting with the mouse button held down) reached it from the computer: moves the Wi-Fi held back or handed over in a bunch, and video frames dropped meanwhile. The notes are in `pc.log` in the app's files on the phone (Android/data/com.stastyle.fdex/files), to find why a drag sometimes stutters.

## v1.10.01

- New: **sound on the computer**. With DeX on a computer, the phone's sound (music, videos, games) now plays in the computer's browser, and the phone stays silent. **Sound on** in the page's top bar leaves the sound on the phone instead; the browser remembers the choice. Browsers start sound only after a click or a key on the page, so the button says **Click for sound** until then.
- DeX on a computer shows one notification on the phone, not two.
- The address on the phone's card and notification follows a network change (another Wi-Fi, or the hotspot turned on) while it waits for a computer.
- **Disconnect** in the browser ends DeX on the computer at once, also while the page is reconnecting; before, it could connect again by itself.
- When DeX on a computer is stopped on the phone, the page says so ("stopped on the phone") instead of trying to reconnect.
- After the page reconnects, a mouse button or key that was held down when the connection dropped no longer stays pressed in DeX.
- The sound setting and the window size sent while the phone is still answering are no longer lost.
- A mouse with extra buttons no longer sends DeX a stray click.

## v1.09.01

- DeX on a computer: the desktop size setting applies at once, while the computer is connected. Before, a new size waited until the browser window changed size or connected again.
- DeX on the TV, in the car and on a computer: changing the desktop size no longer leaves the screen black; the desktop, wallpaper and taskbar come back at the new size.
- DeX on a computer: the page no longer draws pictures out of step with the screen, which could tear text across for a moment while something moved.

## v1.08.01

- New: **updates from inside the app**. F-Dex looks on GitHub for a newer version when it opens (at most twice a day). When there is one, a card at the top says so: **Update** downloads it and hands it to Android, which asks before installing it; **What's new** opens the release page; **Later** hides the card until the next version.
- Settings has an **Updates** row: when F-Dex last looked, and **Check** to look now (or **Update** when a newer version is out).
- The first time, Android asks to allow F-Dex to install apps; allow it and come back, and the update goes on by itself.
- F-Dex checks the download before it installs it: the same SHA-256 that GitHub lists, the F-Dex package, a newer version, and the same signing key as the copy on the phone. A copy installed from elsewhere (signed with another key) says so, instead of failing in Android's installer.
- Android Auto keeps showing F-Dex after an update. Android Auto lists only apps that Android records as installed by Play, so F-Dex hands the update to Android's own installer screen with Play as the source (not a session of its own, and not Shizuku).
- New in Settings: **Android Auto**, only while Android Auto can't list F-Dex (after an install from GitHub or a store app). **Install again** reinstalls the same version, marked as from Play; Android asks first.

## v1.07.01

- New: **DeX in Android Auto**. F-Dex shows up in the car's app list; open it there and the car's screen shows the DeX desktop, at the car screen's own size and density. Android Auto shows apps not from Google Play only with its developer setting "Unknown sources"; "How it works" has the steps.
- The desktop size setting applies in the car too: each size sets how tall the desktop is on the car's screen (Tiny 540 dp, Small 470, Normal 410, Large 360).
- Tap the car's screen to click. An icon on the DeX desktop opens on the second tap (the first selects it); icons on the taskbar and in the apps list open on one.
- Swipe to scroll the window in front, or the window you last tapped in; a quick swipe keeps scrolling a moment and slows down, as on the phone. If a swipe does nothing, tap the arrows button first.
- The small power icon in the corner of the car's screen stops DeX. When another app is on the car's screen, DeX keeps running unseen and comes back when F-Dex is opened again. When Android Auto ends, DeX stops if it was started for the car, or goes back to the phone.
- One screen at a time: the car, the TV, a computer and the phone take DeX from one another. The car then says where DeX went, with **Show DeX here**.
- The phone's main card and notification say when DeX is in the car.
- The car's events (taps, swipes, flings, the screen's size) are written to `car.log` in the app's files on the phone (Android/data/com.stastyle.fdex/files), to find out what went wrong after a drive.
- No driving lock: this version is for testing while parked, and does not limit itself while the car moves.
- Known issue: changing the desktop size while DeX is on the car's screen can leave the car's screen black; set it back to Normal.
- Earlier test builds: 1.05.01 to 1.05.03 (pull request #5).

## v1.06.01

- Fix: F-Dex now sees that Shizuku is installed. Until now, while Shizuku was not running, the first step of "Set up once" offered **Get** instead of **Open** and opened Shizuku's page in Google Play instead of Shizuku itself, so Shizuku could not be started from F-Dex.
- "If something goes wrong" says how to start Shizuku again after a restart: with Wireless debugging, on Wi-Fi.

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
