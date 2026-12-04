# GoLive

Android app: phone screen (game) -> YouTube / Twitch / Facebook / custom RTMP(S). No backend, nothing drawn over the game.

## Features
- Platforms: YouTube, Twitch, Facebook, custom RTMP/RTMPS
- Screen capture + mic / game audio / mix (switch between them while live), mic + game volume, live mute
- Quality presets (480p30 .. 1080p60) + custom bitrate, landscape/portrait
- Overlays: logo/image, text, front face-cam; drag + size + opacity, live updates
- BRB screen, Turbo mode, local recording copy, "stream interrupted" notification, auto-reconnect
- Control while gaming WITHOUT any on-screen button: notification (Stop / BRB / Mute) + Quick Settings tile

## Build (no Android Studio)
Push to GitHub -> Actions builds the APK -> Releases -> download GoLive.apk.

## Notes
- Face cam: landscape games, front camera, Camera2 -> may need the "Flip 180" switch.
- Some games block capture (FLAG_SECURE).
- Not implemented: Twitch/YouTube chat notifications and TTS alerts (need OAuth + server).
