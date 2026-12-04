# GoLive (MVP)

Android app: phone screen (game) -> YouTube Live via RTMP. No backend.

## Run
1. Android Studio (Koala+) -> Open this folder -> Gradle sync (it will create the wrapper jar).
2. Run on a REAL device (Android 10+ for game audio). Emulator won't encode well.
3. YouTube Studio -> Go Live -> copy Stream key -> paste in app -> GO LIVE.

## Files
- StreamService.kt  : foreground service, MediaProjection, RootEncoder GenericStream, auto-reconnect
- BubbleService.kt  : floating stop bubble
- MainActivity.kt   : Compose UI, permissions flow
- Prefs.kt          : presets + settings

## Notes
- RootEncoder via JitPack: com.github.pedroSG94.RootEncoder:library:2.8.2 (if sync fails, check latest tag on GitHub)
- Background mode: after GO LIVE the app goes to background and nothing is drawn over the game. Stop via notification "Stop" button or the GoLive Quick Settings tile (add it: swipe down > edit tiles). The optional floating bubble is OFF by default because overlays get captured into the stream.
- Some games set FLAG_SECURE and block capture.
