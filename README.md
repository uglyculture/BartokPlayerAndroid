# Bartok Player HQ

One-tap access to [Bartok Radio](https://www.mr3-bartok.hu/) — Hungary's classical music radio station.

The goal of this app is to make playing this single radio channel as easy as possible: open the app, tap play, enjoy. No navigating the mediaklikk.hu website, no hunting for the right channel in a multi-station player.

The app connects directly to the 320 kbps MP3 stream (`mr3hq.mp3`) which is not exposed on the official mediaklikk.hu web player (that one uses the separate `mr3.mp3` endpoint). Multiple stream URLs and OGG Vorbis fallbacks are configured for reliability.

## Features

- One-tap playback of Bartok Radio in 320 kbps
- Background playback with media notification (play/pause from lock screen)
- Live program schedule from mediaklikk.hu
- Jump between the works or segments of a programme, when its description lists their times
- Automatic reconnection and stream failover (MP3 + OGG Vorbis)
- Minimal dark theme UI

## Requirements

- Android Studio (includes JDK 17, Android SDK, Gradle)
- Android 8.0+ (API 26) device or emulator

## Build & Run

Open the project in Android Studio, sync Gradle, and run on a device/emulator.

Or from the command line:

```bash
./gradlew assembleDebug
# APK at app/build/outputs/apk/debug/app-debug.apk
```

## Stream URLs

Edit `app/src/main/assets/streams.txt` to add or change streams (one URL per line, `#` for comments).
