# FM Listener

An app for listening to the FM Streamer radio, for Android and iPhone. It does what the web page
does, but keeps playing in the background: a browser tab gets cut off by the phone after 20 or
30 minutes, and the app doesn't.

- **Same look as the web page, built like a phone app:** the departure board's split-flap
  frequency, tuning dial and station list. The top bar and the player (dial and buttons) stay
  in place; only the station list scrolls. When the big frequency scrolls away, the top bar
  shows it small.
- **Plays in the background.** On Android, a media service with the playing notification. On an
  iPhone, background audio. Both have lock-screen controls: play, pause, next and previous
  station.
- **Reconnects by itself** when the stream drops, for example when the radio phone switches
  between Wi-Fi and mobile data.
- **Fits the screen:**
  - phone: top bar, then the frequency and stations, then the player at the bottom;
  - tablet, unfolded foldable or landscape: the player beside the station list;
  - foldable half-folded like a small laptop: the frequency and station on the upright half,
    and the dial, buttons and stations on the flat half.
- **Volume levelling (Android only):** evens out quiet talk and loud ads. Off, Light, Medium or
  Heavy, under More > Sound and visuals.
- **Live visuals (Android only):** LED bars, needle meters or tape strips that move with the
  sound. Tap the visual to change it or turn it off.
- **Signs in the same way as the page:** the radio's address, then a username and password if
  the radio asks for them. On the home Wi-Fi (an address like `192.168.1.20:8000`) no sign-in is
  needed.

It is a [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) project. The
screens and the talking to the radio are shared, written once in
[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/). Only the audio player
is written for each platform: Media3 (ExoPlayer) on Android, AVPlayer on iOS.

## Build and run

This is its own Gradle project, separate from the radio app in the repository root.

### Android

```bash
./gradlew :androidApp:assembleRelease
```

```bash
adb install -r androidApp/build/outputs/apk/release/androidApp-release.apk
```

The release build is signed with the local debug key, like the radio app.

### iPhone and iPad

Needs Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`).

```bash
cd iosApp && xcodegen generate && open FMListener.xcodeproj
```

Pick your team under Signing & Capabilities, then run. The Xcode build runs Gradle to build the
shared Kotlin code first.

## Where things are

| Path | What |
|---|---|
| `shared/src/commonMain/.../data/RadioApi.kt` | The radio's HTTP API: `/status`, `/login`, `/tune`, `/next`, `/radio/on`… and the session cookie |
| `shared/src/commonMain/.../data/Session.kt` | The saved radio address and cookie; turns what was typed into a URL |
| `shared/src/commonMain/.../data/ListenerModel.kt` | Everything the screens show and do; polls `/status` every 5 s while open or playing |
| `shared/src/commonMain/.../data/AudioPlayer.kt` | What each platform's player must do |
| `shared/src/commonMain/.../audio/` | The volume levelling, and the measuring behind the live visuals |
| `shared/src/commonMain/.../ui/` | The screens: setup, the board, flaps, dial, visuals, layouts |
| `shared/src/iosMain/.../IosPlayer.kt` | AVPlayer, the background audio session, the lock-screen card and buttons |
| `androidApp/.../PlaybackService.kt` | The Media3 media service: ExoPlayer, wake locks, reconnects, next and previous |
| `androidApp/.../PlayerSound.kt` | Puts the levelling and the measuring into ExoPlayer's sound path |
| `androidApp/.../AndroidPlayer.kt` | Connects the shared code to the service |
| `iosApp/` | The Swift app that shows the shared screens; `project.yml` makes the Xcode project |

See [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md#the-listener-app) for how it fits with the
radio.
