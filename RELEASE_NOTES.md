# Release notes

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request.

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
