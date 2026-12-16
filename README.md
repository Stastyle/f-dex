<p align="center"><img src="assets/logo.svg" width="128" alt="F-Dex logo"></p>

# F-Dex

Samsung DeX on the phone's own screen, from one quick-settings button. Built for the Galaxy Z Fold inner screen: tap the DeX tile and the phone shows the same DeX desktop it shows on an external monitor, with freeform windows, a taskbar and the keyboard.

F-Dex does not reimplement DeX. One UI already ships the DeX desktop; F-Dex only gives it a screen to run on.

| | |
|---|---|
| Package | `com.stastyle.fdex` |
| Min Android | 14 (API 34), Samsung One UI with DeX |
| Permissions | Notifications, foreground service; Shizuku for the shell-level parts |
| Entry point | Quick-settings tile "DeX", or the F-Dex app |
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

## How it works

- **FdexDisplayService** runs in the Shizuku shell process (`ShellContext` gives it a shell-identity context). It creates a trusted public virtual display with touch support and its own display group. DeX treats that display like an external monitor and starts its desktop (`SecondaryLauncher`) there.
- **DexActivity** shows the display full screen in a `SurfaceView` and forwards touch, keys and the soft keyboard to it. Leaving the activity detaches the surface; the display and its windows stay alive.
- **FdexService** is the foreground service that owns the session and the "DeX is running" notification with its Stop action.
- **FdexTileService** is the quick-settings tile; **DexController** handles start, stop, resize when the fold changes size, and surface hand-over.
- **ShizukuLink** binds the shell-side service through Shizuku's user service API (`IFdexDisplay.aidl`).

Everything stays at the shell/ADB permission level: no root, no system app, no SELinux changes.

## Limitations

- Shizuku must be running. After a reboot, start it again before using the tile.
- Not yet tested: folding the phone while DeX is open, and a physical keyboard or mouse.

## Hebrew / עברית

F-Dex מפעיל את שולחן העבודה של Samsung DeX על המסך הפנימי של הטלפון בלחיצה על כפתור בהגדרות המהירות, כמו בטאבלטים של סמסונג. נדרש Shizuku פועל. בפעם הראשונה בוחרים "One UI Home" ואז "תמיד". כדי לסגור, לוחצים שוב על הכפתור או על "עצור" בהתראה.

## Build

```
./gradlew testReleaseUnitTest assembleRelease
```

Release signing reads `keystore.properties` (see `keystore.properties.example`); the file is not committed. Without it the release APK is left unsigned.

CI (`.github/workflows/ci.yml`) runs the unit tests and an unsigned release build on every push, on the self-hosted runner on the home server. Signed release APKs are built on the owner's PC and attached to GitHub Releases, where Stas App Hub picks them up.

Version rule: `v1.xx.yy`, `xx` = pull-request number, `yy` = commit number within that pull request. See [RELEASE_NOTES.md](RELEASE_NOTES.md).

## License

[MIT](LICENSE)
