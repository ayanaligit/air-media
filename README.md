<p align="center">
  <img src="docs/play-icon-512.png" width="120" alt="Air Media icon">
</p>

<h1 align="center">Air Media: Touch-free media control for Android</h1>

<p align="center">
  Skip songs and change the volume with a wave of your hand.<br>
  On-device hand tracking with the front camera. No internet, no tracking.
</p>

<p align="center">
  <img src="docs/screenshot-1-home-light.png" width="240" alt="Home screen, light theme">
  <img src="docs/screenshot-2-home-dark.png" width="240" alt="Home screen, dark theme">
  <img src="docs/screenshot-3-settings-light.png" width="240" alt="Settings screen">
</p>

## What it does

Air Media lets you control music and video playback without touching your phone, which helps when you're cooking, working out, driving or have wet hands. It watches for simple hand gestures in front of the front camera and sends media commands to whatever app is playing: Spotify, YouTube Music, YouTube, podcast apps, or any app that responds to media buttons.

| Gesture | Action |
|---|---|
| Swipe right → | Next track |
| Swipe left ← | Previous track |
| Swipe up ↑ | Volume up |
| Swipe down ↓ | Volume down |
| Hold an open palm ✋ | Play / pause |

Hold your hand still for a moment until you feel a tick, then make the gesture. After each gesture there is a 1.5 second pause, so one movement never triggers twice.

## Features

- **Works in the background**: keeps listening while you use other apps, with a notification and a Stop button
- **Quick Settings tile**: turn it on and off without opening the app
- **Battery friendly**: the camera runs slowly until a hand appears, and pauses in your pocket or when the phone is face down
- **Adjustable**: sensitivity, left/right swap, vibration feedback
- **Light and dark themes**: follows the system theme, or choose one
- **Private by design**: all processing happens on the phone. The app has no internet permission, and camera frames are never saved or uploaded.

## How it works

```
Front camera (CameraX, 15–30 fps)
  → MediaPipe Hand Landmarker (on-device, CPU)
  → palm position and open-hand detection, confidence filter
  → One Euro smoothing filter
  → gesture state machine: idle → arming (hold still) → armed → cooldown
  → media key events and volume changes (AudioManager)
```

- The recognizer measures swipes relative to the size of your hand, so gestures work at different distances from the camera.
- A swipe must be long, fast, straight and mostly in one direction, which filters out casual movement.
- Analysis runs at ~5 fps when no hand is visible and switches to ~30 fps when one appears. Frame buffers are reused and tracking runs on a low-priority thread, so the UI stays smooth.

## Requirements

- Android 10 (API 29) or newer
- A 64-bit ARM phone (arm64-v8a) with a front camera

## Building

1. Install [Android Studio](https://developer.android.com/studio) (it includes the JDK).
2. Clone the repository and open the folder in Android Studio, or build from the command line:

```bash
./gradlew assembleDebug          # debug APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # unit tests for the recognizer, features and filter
```

Release builds are signed only when `~/.android/airmedia-signing.properties` exists, with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Without it, `assembleRelease` produces an unsigned APK.

## Project layout

| File | Purpose |
|---|---|
| `GestureService.kt` | Foreground service: camera, hand tracking, battery logic |
| `GestureRecognizer.kt` | Gesture state machine (swipes, palm hold, cooldown) |
| `HandFeatures.kt` | Palm centre, hand size and open-palm detection from landmarks |
| `OneEuroFilter.kt` | Jitter smoothing |
| `MediaActions.kt` | Media keys, volume and haptics |
| `MainActivity.kt`, `HandView.kt` | Main screen and live hand panel |
| `SettingsActivity.kt`, `ThemedActivity.kt` | Settings and light/dark theme |
| `GestureTileService.kt` | Quick Settings tile |

## Privacy

See the [privacy policy](app/src/main/assets/privacy.html). In short: no data is collected, stored or shared.

## License

[MIT](LICENSE) © 2026 Ayan

Includes the MediaPipe Hand Landmarker model and library by Google, licensed under Apache 2.0. See [NOTICE](NOTICE).
