# Release notes

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request.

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
