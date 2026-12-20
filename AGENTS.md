# AGENTS.md

Guidance for coding agents (and people) working in this repository.

**What this is:** an Android app that plays the phone's built-in FM radio and streams it as AAC
to a small web page on the local network. The radio side runs as the adb shell user through
[Shizuku](https://shizuku.rikka.app/).

**Read first:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). It explains the two processes,
the audio pipeline, every file, the HTTP API and the watchdog.

## Build and install

```bash
tsbridge/build.sh
```

```bash
./gradlew assembleRelease
```

```bash
adb install-multiple -r app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/baselineProfiles/0/app-release.dm
```

- Install the release build for normal use: it is compiled and several times faster than the
  debug build. Both are signed with the local debug key, so either installs over the other
  and keeps the app's data.
- With more than one device connected, add `-s <serial>` (see `adb devices`).
- The web page is at `http://<phone-ip>:8000/` (the port can be changed in the app).
- `tsbridge/build.sh` builds the in-app Tailscale node (Go, gomobile) into
  `app/libs/tsbridge.aar`. Run it once, and after changing `tsbridge/`. It needs Go, gomobile and
  an Android NDK.
- The listener app in `listener/` is a separate Gradle project (Kotlin Multiplatform). Build it
  from that folder; see [listener/README.md](listener/README.md).
- There are no unit tests. Verify on the phone and in a browser.

## Rules

### Before installing or restarting anything on the phone

The phone may be streaming to someone. Check first:

```bash
curl -s http://<phone-ip>:8000/status
```

If `listeners` is above 0, ask before installing, restarting, or turning the radio off.

### Leave the phone's settings to its owner

- Don't change system, security, battery, accessibility or developer settings over adb
  (`settings put`, `appops`, `dumpsys deviceidle`, and so on). Say what needs changing and let
  the owner do it.
- Don't start, stop or reconfigure Shizuku, Tailscale or other apps for the owner. Don't install
  other apps.
- Read-only commands (`dumpsys`, `logcat`, `ls`, `curl /status`) are fine.

### Code

- **The web page lives in `app/src/main/assets/web/`** (HTML, CSS, JS). Never put HTML, CSS or JS
  inside Kotlin strings.
- **Keep the layering** described in ARCHITECTURE.md: `StreamService` stays thin;
  `StreamController` owns the background jobs; `StreamState` is the single state that both the
  app screen and `/status` read; objects are created in `AppContainer` (no DI framework).
- **Only `radio/FmEngine.kt` runs in the engine (shell) process.** It must not depend on app-side
  classes, coroutines or `AppContainer`. Change its interface in `IFmEngine.aidl`.
- **Coroutines:**
  - Every job has an owner; no `GlobalScope` and no `runBlocking`.
  - Rethrow `CancellationException` when catching broad exceptions.
  - Wrap blocking sockets and pipes in `closeOnCancel(...)`; blocking calls ignore cancellation.
  - Do binder calls on `Dispatchers.IO`.
  - Expose state (anything with a current value) as `StateFlow`. A derived flow becomes a
    `StateFlow` with `stateIn`, seeded with a real starting value, not an empty placeholder.
    Use `SharedFlow` or `Channel` only for one-off events.
- **Radio commands go through `RadioController`** (one `Mutex`), never straight to the engine.
- **Compose:** stateless cards with hoisted callbacks and a `modifier` parameter; collect flows
  with `collectAsStateWithLifecycle`.
- **Unisoc-specific code** (the FM audio path, `fm_record=1`, record source 1998) is only in
  `FmEngine`. Keep it there so another chipset only needs changes in one file.
- **Hidden radio APIs** compile against `:radio-stubs` (`compileOnly`). Add any newly needed
  hidden class or method there with the platform's exact signature.
- **Web page text is for non-technical listeners.** Use plain words like "The radio is off. Tap the
  big button to turn it on." Avoid technical terms.
- When you change behaviour, update `docs/ARCHITECTURE.md` in the same commit.

### Debugging

```bash
adb logcat -s FmEngine AacEncoder EngineConnection HttpServer WebApi
```

```bash
adb shell run-as com.grad1e.fmstreamer tail -50 files/watchdog.log
```

`run-as` only works on the debug build (`./gradlew assembleDebug`).

- The engine logs `capture rms=…` every 5 s. Near 0 means silence.
- If the radio says "needs attention", Shizuku is usually not running. That is for the owner to
  fix.

### Git

- Small commits with a message that says what changed and why.
- Don't commit `local.properties`, `.idea/`, recordings (`experiments/*.wav`), or anything with
  the phone's IP address, serial number, or personal details. This repository is meant to be
  public.
