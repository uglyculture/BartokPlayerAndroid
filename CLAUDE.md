# BartokPlayerAndroid

## Project Overview
Android app that streams and plays Bartók Rádió (Hungarian classical music radio) with background playback, media notification controls, and automatic reconnection.

## Tech Stack
- Kotlin / Jetpack Compose for UI
- Media3 ExoPlayer for audio streaming (MP3, OGG Vorbis, OGG Opus, AAC, HLS)
- Media3 MediaSessionService for background playback with notification
- Material 3 dark theme
- Gradle 8.13 / AGP 8.13.2

## Stream URLs
- Stored in `app/src/main/assets/streams.txt` (one URL per line, `#` for comments)
- Player tries each URL in order; falls back to the next on failure

## Project Structure
- `app/src/main/java/com/bartokplayer/` — Kotlin source
  - `MainActivity.kt` — Compose UI, MediaController connection, schedule display
  - `PlaybackService.kt` — MediaSessionService with ExoPlayer, stream failover
  - `ProgramSchedule.kt` — Fetches program schedule XML from mediaklikk.hu
  - `Separators.kt` — Subprogramme start times, and reading them from descriptions
  - `RecognisedWorks.kt` — Works and the current piece from the speech-recognition server
  - `ProgramDetails.kt`, `ProgramDetailsView.kt` — Descriptions split into fields by the server, and the current position in them
  - `ProgramForm.kt`, `ProgramFormView.kt` — A programme in the server's common form, and how it is shown; the other views are only for a server without forms
  - `RepeatedPerformers.kt` — Names whoever performs throughout a programme once, not at every work
  - `Favorites.kt`, `FavoriteWorks.kt` — Starred programmes and single subprogrammes, and keeping the latter's times up to date
  - `SinglePiece.kt` — A starred subprogramme played by itself, pausing at its end
  - `DayCalendar.kt` — Calendar for jumping to a day of the schedule
  - `SearchScreen.kt` — Search for works or full programmes by composer, conductor, performer, venue, presenter (needs the server)
  - `SavedAudio.kt` — Days the radio has deleted, played from our server's copies; off by default, needs a listening code
- `app/src/main/assets/streams.txt` — Stream URLs
- `app/src/main/res/` — Android resources (icons, themes, strings)

## Build
```bash
./gradlew assembleDebug    # Debug APK → app/build/outputs/apk/debug/
./gradlew assembleRelease  # Release APK
```
Or open in Android Studio and run directly.

Works found by speech recognition come from the server in the BartokAI repository. Pass its address
with `-PbartokServer=http://<address>:8000`; without it the feature is off. Plain http works only in
debug builds.

## Publishing to Google Play
Gradle Play Publisher 3.x (4.x needs AGP 9). For each release:
1. Bump `versionCode` / `versionName` in `app/build.gradle.kts`.
2. Update `app/src/main/play/release-notes/hu-HU/default.txt` (≤ 500 chars).
3. `./gradlew publishReleaseBundle --track internal` (or `alpha` = closed, `beta` = open, `production`).

Signing comes from `keystore.properties`; API access from the service-account key in
`play-service-account.json` (repo root, gitignored). Both stay out of git.

## Notes
- Requires Android SDK with API 35 and JDK 17
- minSdk 26 (Android 8.0+)
- Not self-contained — uses standard Gradle wrapper
