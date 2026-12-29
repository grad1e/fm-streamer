# FM Streamer: how it works

A developer guide to this app, written so the code makes sense after time away from it.

**What the app does:** an old Android phone with an FM tuner listens to FM radio and streams it
as AAC audio to a small web page. Anyone who opens the page in a browser can listen, change the
station, and turn the radio on or off.

**The phone it was built for:** Moto g04s (Unisoc chipset), Android 14. Parts of the radio code
are Unisoc-specific (see [Device-specific parts](#device-specific-parts)).

---

## Contents

1. [The big picture](#the-big-picture)
2. [Why Shizuku is needed](#why-shizuku-is-needed)
3. [Two processes](#two-processes)
4. [The audio pipeline](#the-audio-pipeline)
5. [Code map](#code-map)
6. [What happens when…](#what-happens-when)
7. [The web page and its HTTP API](#the-web-page-and-its-http-api)
8. [The watchdog](#the-watchdog)
9. [Reaching the page from anywhere (Tailscale)](#reaching-the-page-from-anywhere-tailscale)
10. [The listener app](#the-listener-app)
11. [Saved data](#saved-data)
12. [Threading and coroutine rules](#threading-and-coroutine-rules)
13. [Device-specific parts](#device-specific-parts)
14. [Build, install, debug](#build-install-debug)
15. [Gotchas](#gotchas-learned-the-hard-way)

---

## The big picture

```mermaid
flowchart LR
  subgraph shell["Engine process (shell uid 2000, started by Shizuku)"]
    T[FM tuner<br/>RadioTuner] --> R[AudioRecord<br/>source 1998]
    R --> P[(PCM pipe)]
  end
  subgraph app["App process (com.grad1e.fmstreamer)"]
    P --> E[AacEncoder<br/>MediaCodec AAC-LC 128 kbps<br/>HE-AAC 64 kbps on mobile data]
    E --> B[LiveBuffer<br/>last 10 s of frames]
    B --> A[AudioStream]
    A --> H[HttpServer :8000]
    W[WebAssets<br/>assets/web] --> H
    C[RadioController] -- AIDL binder --> shell
  end
  H -- /stream, /status, POST /tune … --> Browser
```

In one sentence: **the engine records the tuner as raw PCM, sends it through a pipe to the app,
and the app encodes it to AAC and serves it over HTTP to every connected browser.**

The phone needs wired earphones plugged in, because they are the FM antenna.

---

## Why Shizuku is needed

Normal Android apps **cannot** use the FM radio directly:

- The broadcast-radio API (`android.hardware.radio.RadioManager`) is hidden and requires the
  system permission `ACCESS_BROADCAST_RADIO`.
- Recording the tuner (`AudioRecord` with the hidden source `RADIO_TUNER` = 1998) requires
  `CAPTURE_AUDIO_OUTPUT`, also a system permission.

The **adb shell user (uid 2000)** has both. [Shizuku](https://shizuku.rikka.app/) is an app that
runs a process as the shell user (it's started over wireless debugging) and lets other apps run
their own code inside a "user service" with that identity. That is what `FmEngine` is.

So the app is split in two:

| | App process | Engine process |
|---|---|---|
| Runs as | the app's own uid | shell (uid 2000) |
| Started by | Android (activity, service, boot) | Shizuku, when the app binds |
| Code | everything except `FmEngine` | `radio/FmEngine.kt` only |
| Can | serve HTTP, encode, show UI | tune, record the tuner, `am force-stop` |

**If Shizuku isn't running, there is no radio.** The app keeps running, serves the page (which
says "The radio phone needs attention"), and connects again on its own when Shizuku comes back
(`EngineConnection` listens for Shizuku's binder).

---

## Two processes

The processes talk through an AIDL interface:
[`IFmEngine.aidl`](../app/src/main/aidl/com/example/fmstreamer/radio/IFmEngine.aidl).

| Call | What it does |
|---|---|
| `start(khz)` | Opens the tuner (if needed), tunes, switches on the FM audio path, starts recording |
| `stop()` | Stops recording, switches off the audio path, closes the tuner |
| `tune(khz)` | Changes station on an open tuner |
| `status()` | JSON `{on, khz, ps, rt, bytes, rms, signal}`: RDS name (`ps`), RDS text (`rt`), sound level (`rms`), signal strength in dBm (`signal`, left out if the radio doesn't say) |
| `audio()` | Returns the read end of a new pipe that carries live PCM; replaces any older pipe |
| `scan()` | Lists the stations the tuner can receive, and visits each to measure its strength: JSON `[{khz, ps, signal}]` |
| `forceStop(pkg)` | Runs `am force-stop` (used on the stock FM app) |
| `destroy()` | Shizuku's fixed transaction code for unbinding; stops and exits |

**Binding** is done by [`EngineConnection`](../app/src/main/kotlin/com/example/fmstreamer/radio/EngineConnection.kt):

- `open()` registers Shizuku listeners. When Shizuku's binder appears (or permission is granted)
  it calls `bindUserService`. The connected engine is published as
  `engine: StateFlow<IFmEngine?>`. `null` means no engine.
- The user-service `version` is the APK's `lastUpdateTime`, so **installing a new APK gives a
  fresh engine process** with the new code.
- `close()` unbinds with `remove = false`. Removing (killing) the engine here raced with a quick
  restart binding it again, so it's left to die with the app process.

**The radio-stubs module.** The hidden `android.hardware.radio.*` classes are not in the public
SDK, so `:radio-stubs` has small Java stand-ins with the same signatures. The app uses them as
`compileOnly`: they let the code compile, and at runtime the phone's real classes are used.

---

## The audio pipeline

```
tuner ─► AudioRecord (44.1 kHz, stereo, 16-bit PCM)      [engine, thread "fm-capture"]
      ─► pipe (ParcelFileDescriptor)                       [crosses processes]
      ─► AacEncoder (MediaCodec, AAC-LC 128 kbps;          [app, IO dispatcher]
                     HE-AAC 64 kbps on mobile data)
      ─► + 7-byte ADTS header on each frame
      ─► LiveBuffer (ring of ~10 s, frames numbered 0,1,2…)
      ─► AudioStream.send() per listener ─► HTTP /stream (audio/aac)
```

Key ideas:

- **One encoder, many listeners.** Audio is encoded once into `LiveBuffer`, and every listener
  reads the same frames. Each AAC frame is 1024 samples (about 23 ms), so about 44 frames a
  second. HE-AAC frames are 2048 samples (about 46 ms), so on mobile data the buffer holds
  about 20 s and a new listener's head start is about 4 s.
- **Frames are numbered.** `LiveBuffer.next` is the number the next frame gets. A reader asks
  for frame `n` with `get(n, waitMs)`. If `n` is no longer kept, it gets the oldest one. If `n`
  isn't encoded yet, it waits for it (on a `StateFlow`, not a busy loop).
- **A new listener first gets the last ~2 s** (`BURST_FRAMES`) so playback starts at once.
- **ADTS framing** makes each frame self-describing, so a browser can start at any frame. That
  is why there's no container format (no MP4/HLS).
- **About 58 MB per hour per listener** at 128 kbps. **On mobile data the encoder runs HE-AAC
  at 64 kbps** (about 29 MB per hour): over 4G through Tailscale the phone delivered only about
  112 kbps, too little for 128. HE-AAC (AAC-LC at half the sample rate plus SBR, which rebuilds
  the high frequencies) keeps the station's full range up to about 15.5 kHz, where AAC-LC at
  64 kbps cut at about 13 kHz. If the phone's encoder refuses HE-AAC, `AacEncoder` falls back to
  AAC-LC.
- **HE-AAC in ADTS** uses "implicit signalling": the header says AAC-LC at 22.05 kHz, and the
  decoder finds the SBR data in the frames and plays at 44.1 kHz.
- **Only a real switch counts.** `PhoneNetwork.mobileData()` ignores losing the default network
  for a moment (Wi-Fi down, 4G not up yet) and waits for the next network, so a Wi-Fi drop
  changes the format once, not twice.
- **Switching network ends every stream.** `StreamController` starts a new encoder when the
  phone moves between Wi-Fi and mobile data (`PhoneNetwork.mobileData()`), and calls
  `LiveBuffer.newFormat()`: the buffer is emptied and each `AudioStream.send` returns, because
  AAC-LC and HE-AAC frames shouldn't be mixed in one connection. The page's player sees the
  stream end and reconnects a second later on the new format.
- **The engine also measures loudness** (`rms`, every 5 s). The watchdog uses it to detect
  silence, because the recorder keeps delivering (silent) buffers even when the tuner has lost
  its audio path.

### Station changes without a gap ("mark")

When the station changes, the browser must not hear the old station for a few seconds from
the buffer:

1. `RadioController.tune()` notes `live.next` before tuning, tunes, then sets
   `lastTuneMark = max(before, live.next) + 13`. 13 frames (about 0.3 s) is the measured delay
   from tune to the new audio reaching the encoder.
2. It waits 800 ms so some of the new station is already buffered, then answers
   `{"ok":true,"mark":N}`.
3. The page opens a **second** `<audio>` player at `/stream?mark=N`. The server starts that
   player exactly at frame N.
4. The old player keeps playing until the new one fires `playing`, then the page swaps them.
   Sound and screen change together.
5. If the new player errors or hasn't started within 20 s, the page drops it, says "The new
   station isn't coming through yet. Trying again…" and reconnects. It never says "Playing"
   before sound has started.

---

## Code map

All Kotlin is under `app/src/main/kotlin/com/example/fmstreamer/`.

### Top level

| File | Role |
|---|---|
| `AppContainer.kt` | Manual dependency injection. Creates every long-lived object once; `App` (the `Application`) holds it; `context.appContainer` gets it anywhere. Also holds the shared `state` and `runLock`, and `users` (the people who may sign in). |
| `Cancellation.kt` | `closeOnCancel(resource) { … }`: closes a socket or pipe the moment the coroutine is cancelled (see [threading](#threading-and-coroutine-rules)). |

### `radio/`: talking to the FM hardware

| File | Role |
|---|---|
| `FmEngine.kt` | **Runs in the engine process.** Tuner, Unisoc audio path, `AudioRecord` capture thread, PCM pipe, RDS, scan. Plain threads and `synchronized`, no coroutines. |
| `EngineConnection.kt` | Binds `FmEngine` through Shizuku; `engine` StateFlow; `ShizukuStatus` for the UI. The engine is only bound while streaming, so with streaming off Shizuku counts as fine when it is running and allowed; "connecting" only shows while streaming waits for the engine. |
| `RadioController.kt` | The app-side API for the radio: `start`, `stop`, `restart`, `turnOn/turnOff(reason)`, `tune`, `step(±1)`, `scan`, `refresh`. Every call is a `suspend` function behind one `Mutex`, so radio commands never overlap. Publishes `status: StateFlow<RadioStatus>`. |
| `Antenna.kt` | Are wired earphones plugged in? `changes()` is a `callbackFlow` over `AudioDeviceCallback`. |
| `PhoneBattery.kt` | Battery percent and charging state, read from the sticky `ACTION_BATTERY_CHANGED` broadcast (no permission needed). |
| `PhoneNetwork.kt` | `mobileData()`: is the phone's internet going over mobile data (Wi-Fi off)? A `callbackFlow` over the default-network callback. Picks the stream bitrate and shows on Home. |

### `audio/`

| File | Role |
|---|---|
| `AacEncoder.kt` | PCM pipe to AAC frames (AAC-LC, or HE-AAC with a fallback to AAC-LC) to `LiveBuffer`. Builds the ADTS header. |
| `LiveBuffer.kt` | The numbered ring buffer described above. One writer, many readers. `newFormat()` empties it and tells readers to stop. |

### `service/`: what runs in the background

| File | Role |
|---|---|
| `StreamService.kt` | The foreground service (`specialUse`). Thin: shows the notification, holds wake locks while the radio is on, and runs `StreamController` for as long as the service lives. `start(ctx)` and `stop(ctx)` live here. |
| `StreamController.kt` | **The heart.** `run()` starts everything in a `supervisorScope`: `publishState`, `serve` (HTTP, on 127.0.0.1 and Wi-Fi only), `encodeWhileConnected`, `followEngine`, `pollRadio`, `logListens`, the Tailscale node, `DataMeter`, `Watchdog`. Cancelling `run()` stops it all, turns the radio off and ends every open listen in the history. |
| `StreamState.kt` | One immutable snapshot of everything: running, engine connected, antenna, radio status, radioWanted, audio flowing (`live`), listener count, stations. **The app screen and the web page's `/status` both read this.** |
| `DataMeter.kt` | While streaming runs, reads Android's whole-device traffic counters (`TrafficStats.getTotal*` minus the loopback interface `lo`, and `getMobile*`) every 2 s: a smoothed upload speed, and today's totals (sent plus received) for mobile data and Wi-Fi. Both the per-app counters and the device totals count the loopback hop between the web server and the in-app Tailscale node, so a tailnet listener counted twice (one 128 kbps listener showed about 345 kbps); hence the device totals minus `lo`. The phone is only the radio, so the device numbers are the stream plus Tailscale. Saved in `data_use` prefs with their day; the app shows zero for a new day until streaming adds to it. When a day ends (at midnight while streaming, or on the next start if the phone wasn't streaming), its totals move into a history of the last 30 days (`days`), which the Listening calendar shows per day. Runs on `Dispatchers.IO` (the counters are binder calls). |
| `Watchdog.kt` | Health checks every 20 s (see [below](#the-watchdog)). |
| `WakeLocks.kt` | `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_HIGH_PERF` (tag `fmstreamer:radio`), held only while the radio is on, so it works with the screen off. |
| `StreamNotification.kt` | The ongoing notification, with a Stop action. Says who is listening (the signed-in username, or the device on the home Wi-Fi: "Asha and iPhone · Safari listening") and the station ("MANGO · 91.9 MHz"); with nobody listening, the page's Wi-Fi addresses. Channel `stream_listeners`: default importance so it shows on the lock screen with its words and as a status-bar icon, but no sound, no vibration, and updates never alert again. It has a new id because the earlier silent `stream` channel's importance couldn't be raised in place. |
| `BootReceiver.kt` | On boot or app update, starts the service if `settings.enabled`. |

### `web/`: the HTTP side

| File | Role |
|---|---|
| `HttpServer.kt` | A minimal HTTP/1.0 server: one `ServerSocket` per address it is given (never all networks), one coroutine per connection, answers and closes. Parses the request line (method, path, query), the headers (names lower-cased), the sender's IP (`Request.client`, `Request.loopback`; `Request.clientAddress()` gives the proxy's forwarded address for loopback requests) and, for a POST, a body of up to 2 KB (`Content-Length`; `Request.form()` decodes it). The request head is capped at 64 lines and 16 KB and must arrive within 10 s, so one bad client can't fill memory or hold a connection. `Response.Body` can carry extra headers (such as `Content-Range`, or a `Cache-Control` that replaces the default `no-cache`). No dependencies. |
| `WebApi.kt` | The routes (see [HTTP API](#http-api)) and the `/status` JSON. Answers Safari's `Range: bytes=0-1` check on `/stream` with just those bytes (`probe`), so it isn't counted as a listener. |
| `AudioStream.kt` | Writes `LiveBuffer` frames to one listener until the format changes; counts listeners (`listeners` StateFlow: open stream connections, so a station change briefly counts a device twice while its old and new players overlap). `sample(n)`: the first n bytes of recent audio, for range checks. |
| `DeviceName.kt` | `deviceName(userAgent)`: a short device name such as "Android · Chrome" or "iPhone · Safari" for the listening history. |
| `WebAssets.kt` | Serves files from `assets/web/` with a MIME type; caches them; rejects `..`. |
| `Artwork.kt` | Draws the page's pictures as PNG on the phone: the lock-screen artwork (the frequency on split-flap tiles, the station name under them) and the home-screen icon ("FM" on two tiles). PNG because iPhones show an SVG blurry on the lock screen. Keeps the last 12. |
| `LocalAddresses.kt` | `wifiAddresses()`: the phone's IPv4 addresses on Wi-Fi (not mobile data, not a VPN), where the server listens and what the Setup page and notification show; `LOOPBACK` (127.0.0.1). `PhoneNetwork.wifiAddresses()` is the same as a flow that follows Wi-Fi changes. |
| `SignInGate.kt` | Keeps the page private on the internet: requests on 127.0.0.1 (from the in-app Tailscale node) need a signed-in phone. Handles `POST /login`, the `session` cookie and `SignInLimit` (wrong tries). See [Signing in](#signing-in). |
| `TailscaleNode.kt` | Runs the app's own Tailscale node (the Go library from `tsbridge/`) while streaming runs; sends it the phone's network interfaces on every network change; publishes `status: StateFlow<TailnetStatus>` for the Setup page; `signIn()` and `signOut()`. See [Reaching the page from anywhere](#reaching-the-page-from-anywhere-tailscale). |

### `data/`: saved state

| File | Role |
|---|---|
| `Settings.kt` | `port` (default 8000), `enabled`, `radioWanted`, and `publicAddress` (the page's domain, for the sign-in details shared with each person). SharedPreferences `settings`. |
| `Stations.kt` | The saved station list, custom names, learned RDS names, current station. SharedPreferences `stations`. Frequency helpers: `normalize`, `fromKhz`, `toKhz`. |
| `EventLog.kt` | Appends to `files/watchdog.log` (trimmed to 500 lines when big); `recent` StateFlow (last 15) for the Recent events list on the app's Setup page. |
| `Users.kt` | The people who may listen from the internet: names, password hashes (PBKDF2) and signed-in sessions, in `files/users.json`. `people` and `sessions` are `StateFlow`s. Also `suggestPassword()`. See [Signing in](#signing-in). |
| `ListenLog.kt` | The listening history: who listened (IP + device, and the signed-in name from the internet), when, for how long, which stations. `files/listens.jsonl`, last 30 days. See [Listening history](#listening-history). |

### `ui/`: the app screen (Jetpack Compose)

The screen is designed as a wall calendar (see `PRODUCT.md` and the direction contract in
`.impeccable/surfaces/`): one huge numeral for the frequency, hairline regions instead of cards,
and the listening history as a month grid. Problems lead: a failed check moves to the top of Home
with its fix, and Home's tab carries a red badge on every page. The frame ends at the keyboard's
top edge and hides the bottom bar while it's open, so text fields stay in view (the activity
uses `adjustResize`, so the system doesn't also pan the window) and, in landscape, for side nav bars and cutouts, holding pages to
640dp wide. Typing in progress and the open checks list are saveable, so they survive switching
pages and rotating.

| File | Role |
|---|---|
| `MainActivity.kt` | Collects the state and shows the current page in `AppFrame`. Re-checks device setup on resume. |
| `Pages.kt` | `Page` (Home, Listening, Stations, Users, Setup), `AppFrame` (top bar with the page name and date, the page, Material bottom navigation bar; Back returns Home; a red badge on Home while a check fails, a saffron one on Listening while someone listens; each page keeps its scroll), and the five pages. Pages switch instantly (no cross-fade, which kept two pages drawing on every frame). Home holds problems, the status leaf and the checks line. |
| `MainViewModel.kt` | Exposes the state flows to the UI (Shizuku status every 2 s, battery, addresses and a clock every 30 s while visible, the battery and addresses read on IO) and the actions (start/stop, port, station edits, scan, adding and removing people, new passwords; hashing runs off the main thread, and `usersAction` holds progress, errors and the details to send). Its `stream` drops the sound level (`rms`) and the signal strength, which the screen never shows: they change every few seconds and would recompose the whole screen. |
| `StatusCard.kt` | `StatusLeaf`: on-air chip, the frequency numeral (turns like a calendar leaf on change, or cuts when system animations are off), station, song, listening now / listened today / battery, Start or Stop. `DataUseSection` (Home, under the checks): sending now in kbps, mobile data today, Wi-Fi today, in the same three-fact style. |
| `UsersPage.kt` | The Users page, laid out like Stations. **Send to …** leads the page right after adding someone or a new password: link, username and the password (shown only then), Share and Done. **People:** one row per person (name; phone and when last seen, or "2 phones", or "Not signed in yet"; the saffron Listening tag while their stream from the internet is open). Tap a row to open it in place: each phone, Remove (asks first), Close, New password (a suggested password and Save, in the same place). The last row, **Add a person**, opens the form (username, password with a button for another suggestion); with nobody added the form is open. **Your domain** last. |
| `SetupCards.kt` | `healthChecks()` (Shizuku, earphones, unrestricted battery, notifications, each with its fix), `ProblemsBlock`, `ChecksSection`, `AddressSection` (Wi-Fi URLs and the port field, always visible, with Save), `TailscaleSection` (account, tailnet address, Sign in / Sign out with a confirm), `DomainField` (the page's domain; also used on the Users page), `LogSection` (newest first). |
| `ListeningCard.kt` | `ListeningSection`: from the Sunday of the oldest kept day's week to this Saturday (5 or 6 weeks, so all 30 days show), each day shaded by minutes listened; tap a day to see its totals in the Home three-fact style (listened, mobile data, Wi-Fi; a dash where no data use was recorded) and its listens. Fixed to the last 30 days: no paging to other months, since the listen and data histories only keep 30 days. On a narrow phone the grid widens into the side margins so each day is a 48dp touch target; each day is one TalkBack stop. |
| `StationsCard.kt` | The Stations page, in two regions. **Saved stations:** one row per station (frequency in the calendar numerals, name, and "Broadcasts X" when a custom name hides a different RDS name). Drag a row's handle to move it: the other rows step aside (each row's own height is measured, so taller rows still drop where they look), the page scrolls when the row is held near the top or bottom edge (`LocalPageViewport` from `Pages.kt`), and the new order is saved on release. Handles are locked while a station is open for editing. Screen readers get Move up / Move down actions on the handle. Tap a row to edit it in place: name field, a "Use the name it broadcasts" box (shown when the station sends an RDS name; ticked when it has no custom name, it locks the field to the RDS name, puts the keyboard away, and saving clears the custom name), Remove, Cancel, Save. **Add a station:** Scan for stations (lists all it finds, strongest first, with the signal in words and Saved on the ones already in the list; when it can't run, the hint says why: radio off, or the radio needs attention) with Add / Add all for new finds, then a frequency field that checks 87.5–108.0 and already-saved stations. |
| `ScreenPreviews.kt` | Compose previews with synthetic data: Home on air (light and dark, and at font scale 1.5), a problem state, stopped at font scale 1.3, and the Listening (also on a 360dp phone), Stations and Setup pages. Focus is kept out of the previews, since the renderer starts in keyboard mode and would draw a focus fill the phone never shows. The README's app images in `docs/images/app-*.png` come from these: `android preview render app --fqn=com.example.fmstreamer.ui.ScreenPreviewsKt.<Name>`, scaled to 672 px wide. |
| `components/Common.kt` | `Section` (title row, content, hairline), `Rule`, `Hint`, `CheckRow`, `IconAction`. |
| `components/Icons.kt` | The few Material icons the screen uses, built from their paths (no icons library). |
| `theme/` | Fixed calendar palette (no dynamic color) for day and night, Material color roles mapped onto it, `Calendar.colors` for saffron and the day fills, Barlow Condensed (`res/font`, OFL) for numerals. |

### `assets/web/`: the web page

| File | Role |
|---|---|
| `index.html` | Page structure, a railway departure board laid out like the listener app: a fixed top bar (the network, battery and ⋮ menu of the radio phone), the frequency on split-flap tiles, station name, visual, song, "No saved station here / Back to …", the station rows and the "Sound not working?" link, and a player fixed at the bottom (dial, ⏮ ▶ ⏭, a line of words). Also the full-screen visual and the "Sound and visuals" sheet. |
| `app.css` | Styles. Dark only (the board). Barlow Condensed for the board's letters and numbers, Barlow for sentences. On phones only the part between the top bar and the player scrolls. On wide screens (at least 600 px and wider than tall: a computer, or a tablet or phone on its side) the stations stand beside the player and scroll by themselves; the frequency and names scroll too when they don't fit, and on a phone on its side the song is cut after two lines. The sign-in page uses this file too. |
| `app.js` | Player logic, polling, station changes, the dial wiring, the flaps (`setFlaps`: changed tiles flip once on a station change, not while dragging the dial, not with reduced motion), network and battery, Media Session (lock-screen controls and `/art.png` artwork, set only when the station or song changes). |
| `sound.js` | `createSound({canvas, box, full, player, onFail})`: volume levelling and the three moving visuals, in the browser (see [Levelling and visuals](#levelling-and-visuals-soundjs)). |
| `dial.js` | `createDial(canvas, {onMove, onSettle})`: the canvas tuning dial. |
| `fonts/` | Barlow and Barlow Condensed (WOFF2, SIL OFL 1.1: `docs/licenses/Barlow-OFL.txt` and `BarlowCondensed-OFL.txt`), served from the phone so the page looks right without internet. |
| `manifest.json` | So the page can be added to a home screen; its icons are `/icon.png?size=192` and `512`. The page also links `/icon.png?size=180` as the iPhone home-screen icon. |

### Other folders

- `radio-stubs/`: compile-time stand-ins for the hidden radio API (see above).
- `tsbridge/`: the Go side of the Tailscale node, built into `app/libs/tsbridge.aar` by
  `tsbridge/build.sh` (gomobile, arm64 only). The `.aar` is not committed.
- `experiments/direct-fm/`: the original standalone Java tests (`FmCap`, `FmFull`) that were run
  with `app_process` over adb to discover the Unisoc FM sequence. Not part of the app; kept as
  reference.

---

## What happens when…

### The service starts (button in the app, boot, or app update)

1. `StreamService.start()` sets `enabled = true`, `radioWanted = true`, and starts the service.
2. `onCreate` goes foreground and launches `StreamController.run()`.
3. `run()` takes `runLock` (so an old run's teardown always finishes before a new run), calls
   `engine.open()`, and launches the six jobs.
4. When Shizuku gives us the engine, `followEngine` logs "Shizuku engine connected",
   force-stops the stock FM app, and calls `radio.start()` if `radioWanted`.
5. `encodeWhileConnected` asks the engine for an `audio()` pipe and encodes it. If the encoder
   fails, it waits 1 s and starts again on a new pipe.

After a **reboot** the service starts about 25 s after boot, then waits until Shizuku is
running. With a Shizuku version that starts itself on boot, no one has to touch the phone.

### A browser opens the page and presses Play

1. `GET /` serves `index.html`, and then `/app.css`, `/dial.js`, `/app.js`.
2. The page polls `GET /status` every 5 s and draws everything from it.
3. Play: if `radioWanted` is false, the page POSTs `/radio/on` first. Then
   `audio.src = /stream`.
4. `/stream` calls `onListener()`, which turns the radio on if it was off, then
   `AudioStream.send()` writes frames until the browser disconnects. Around the send,
   `ListenLog.connected()` / `disconnected()` record the listen (see below).

### Listening history

`ListenLog` turns audio connections into listens:

- A **device** is the pair (IP address, device name from the User-Agent), plus the signed-in
  name for a listener from the internet. Behind a proxy on the phone itself (a loopback
  connection, such as the in-app Tailscale node), the IP is the last
  `X-Forwarded-For` entry: the one the proxy added. Earlier entries come from the client.
- The page opens a new `/stream` on every station change and reconnect, so a listen stays open
  while its device has at least one connection, and ends **60 s** after its last one closes.
  `StreamController.logListens()` checks every 10 s (on `Dispatchers.IO`, since ending a listen
  writes the file) and tells the log which station is on air.
- **Stations heard:** each listen keeps one entry per frequency change, at most 50. A saved
  station shows as "Name (91.9)"; an unsaved one only as "91.9 MHz" (entries saved before as "91.9 FM" are
  shown the same way), because the name a station
  broadcasts often scrolls word by word. A rename (or a changed remembered name) updates the
  entry instead of adding one. Only devices connected at that moment get the new station: one
  waiting out its 60 s catches up if it reconnects.
- Listens under 10 s (a browser probing the stream, a page opened and closed) are dropped.
- Finished listens are appended to `files/listens.jsonl`. When entries older than 30 days need
  removing, the whole file is rewritten with `AtomicFile`, so a crash part-way can't empty it.
  Writes happen outside the lock socket threads use; a failed write is logged to the event log
  and never stops streaming.
- What a browser can't tell us: Chrome on Android always sends "Android 10; K", so the real
  Android version and phone model are unknown (shown as "Android · Chrome"). MAC addresses and
  Wi-Fi device names aren't readable by apps on Android 10+; the router's client list has them.
  Two devices with the same browser behind one IP (for example behind the same home router)
  count as one.

### Changing station (station button, ⏮ ⏭, or the dial)

See [mark](#station-changes-without-a-gap-mark).

- **Station card:** the tapped card shows "Tuning…" with a spinner (`pendingF`) while the change
  runs; the other cards fade and the old one drops its highlight.
- **Dial:** it calls `onMove` while it's dragged (only the display changes), then `onSettle`
  600 ms after the user lets go, which POSTs `/tune?f=…`. A drag that stops within 0.3 MHz of a
  saved station lands on that station. While the tune runs, the page keeps showing the chosen
  frequency (`dialTarget`), not the old one from `/status`.
- **Between saved stations:** the page shows "No saved station here" and a **Back to <last
  station>** button (`lastSavedF`), since an unsaved frequency is usually just hiss.

### Stop on the web page

1. The page stops its own player, then POSTs `/radio/off`.
2. The server waits up to 3 s for the listener count to drop to 0. Its own player is
   disconnecting.
3. If someone else is still listening: `{"ok":false,"others":n}`, and the radio stays on.
4. Otherwise `radio.turnOff()`: `radioWanted = false`, radio stopped, wake locks released.
5. Other open pages see `radioWanted: false` in `/status` and stop too.

### Nobody listening

After **5 minutes with no listeners**, the watchdog turns the radio off (`radioWanted = false`).
The next listener that connects to `/stream` turns it back on.

### Stop in the app (or the notification)

`StreamService.stop()` sets `enabled = false` (so a reboot doesn't restart it) and stops the
service. The service is destroyed, so the controller's coroutine is cancelled. Its `finally`
turns the radio off, unbinds the engine, and resets the state. The HTTP port closes at once
because of `closeOnCancel`.

### Changing the port in the app

`settings.port` is a StateFlow; `serve()` uses `collectLatest`, so the old server is cancelled
(its socket closed) and a new one starts on the new port, with no service restart.

---

## The web page and its HTTP API

### HTTP API

| Method | Path | Answer |
|---|---|---|
| GET | `/`, `/app.js`, … | Files from `assets/web/` |
| GET | `/stream[?mark=N]` | Endless `audio/aac` (ADTS; AAC-LC on Wi-Fi, HE-AAC on mobile data). Turns the radio on if it was off. Ends when the phone switches between Wi-Fi and mobile data. A request with a bounded `Range` (`bytes=0-1`, which Safari sends before it plays) gets `206 Partial Content` with just those bytes of recent audio and isn't counted as a listener; before this, every iPhone counted twice and pulled the stream twice. With no audio yet (radio off) it's served as a normal stream. Each stream logs its open and close (`adb logcat -s WebApi`). |
| GET | `/status` | JSON, below (from the internet, every route here but a few plain files needs a [signed-in phone](#signing-in)) |
| GET | `/art.png?f=91.9&size=512` | The lock-screen picture for a frequency (its name from the saved stations, or the broadcast name if it's playing). No `f`: the playing one. Only the playing or a saved frequency (else 404). `size` is 96, 180, 192, 256 or 512 (default 512). Cached for an hour by the browser (the page adds the name to the URL, so a rename shows). |
| GET | `/icon.png?size=180` | The page's icon, "FM" on flaps. |
| POST | `/tune?f=93.5` | Tune; `{"ok":true,"mark":N}` |
| POST | `/next`, `/prev` | Next or previous saved station; same answer as `/tune` |
| POST | `/restart` | Stop and start the radio (the "Sound not working?" link uses it when audio isn't flowing) |
| POST | `/radio/on` | `{"ok":true}` |
| POST | `/radio/off` | `{"ok":true}` or `{"ok":false,"others":n}` |
| POST | `/login` | From the internet only. Form body `name`, `password`. `200 {"ok":true}` with the `session` cookie, `401 {"ok":false}`, or `429 {"ok":false,"wait":<minutes>}`. See [Signing in](#signing-in) |

`/status` example:

```json
{
  "ok": true,               // engine connected (false = Shizuku not running)
  "busy": null,
  "live": true,             // audio frames arrived in the last 5 s
  "radioOn": true,
  "radioWanted": true,      // false after Stop or idle-off
  "antenna": true,          // earphones plugged in
  "listeners": 1,
  "network": "wifi",        // how the radio phone reaches the internet: "wifi" or "mobile"
  "battery": {"percent": 68, "charging": false},
  "frequency": "91.9",
  "station": "MANGO",       // custom name, else RDS name
  "song": "…",              // RDS radio text
  "details": {              // for the listener app's station details; null while the radio is off
    "broadcastName": "MANGO", // RDS name, or null
    "levelDb": -14,         // sound level, dB below full scale; null for 10 s after a tune, or with no sound at all
    "signalDbm": -68,       // how strongly the station is received (about -60 strong, below about -90 noise), or null
    "codec": "AAC-LC", "kbps": 128, "sampleRate": 44100, "channels": 2 // absent while no encoder runs
  },
  "stations": [{"f": "91.9", "name": "MANGO"}, …]
}
```

### Page behaviour worth knowing (`app.js`)

- **Two players.** `audio` is the current `<audio>`; during a station change a second one loads
  the new station and they swap when it starts playing.
- **Freeze detection:** if `currentTime` hasn't moved for 12 s, it reconnects.
- **"· playing" means sound.** The station card's "playing" mark follows the real player events
  (`body.playing`, set on `playing`, cleared on `waiting`, `stalled`, `pause`, `error`), not
  just the station that's tuned.
- **Messages** under the big button (`hint()`) explain the state in plain words: playing, reconnecting,
  radio off, and so on.
- **The page looks the same playing or stopped.** Once the big tiles have scrolled away, the top bar
  shows the frequency and station small.
- **Problems** (radio out of reach, antenna unplugged, radio phone needs attention) show in a red strip
  under the top bar until they are fixed. A ring turns around the big button while the page is
  connecting or changing station.
- **A `/status` answer that was asked for before Play was tapped is ignored.** It may still say the
  radio is off, which would stop the page again.
- **Media Session**: play, pause and next/previous work from the lock screen or headphones.

### Levelling and visuals (`sound.js`)

- **Opened from "Sound and visuals"** in the ⋮ menu. Each device keeps its own choice
  (`localStorage`). Levelling starts Off. The visual starts as LED bars on a computer
  and Off on a phone.
- **With both off the player plays straight to the speaker**, as if the file weren't there. With one
  on, the player goes through Web Audio: a 0.2 s hold, the gain, a limiter, then the speaker.
- **Levelling** follows the listener app's `Leveller.kt`: loudness as the ear hears it (BS.1770),
  pulled toward -14 LUFS; down fast, up at most 3 dB a second. It uses only built-in nodes, since
  an AudioWorklet needs https and the page is plain http on the home Wi-Fi.
- **Not on iPhone or iPad:** they can pause Web Audio when the screen locks, which would stop the
  radio. The link is hidden there.
- **Hearing the radio comes first:** a player goes through Web Audio only once that is running. If it
  stops, or gives only silence for 6 s before any sound was heard, `onFail` starts a plain player
  instead and closes the full screen. A new choice in the sheet tries Web Audio again.
- **Three visuals, as in the listener app's `Visuals.kt`:** LED bars (20 bands from bass to treble),
  needle meters and tape strips (left and right loudness). The sheet shows a small live one of each.
  With the browser's reduced-motion setting on, they stay still.
- **Tapping the visual fills the screen with it**: the arrow and the station on top, the visual, the
  song below, no buttons. The arrow, Back or Escape closes it, and so does the phone's screen going
  off. It keeps the screen lit only where the browser allows that, which needs https.
- **The visuals' canvases stay off the graphics chip** (`willReadFrequently`). In Android Chrome a
  screen going off in the middle of a drawing blocked the page, and the sound, for 20 seconds.

### The dial (`dial.js`)

- Values are in tenths of MHz (875 to 1080). 5 px per 0.1 MHz.
- Ticks: tall every 1 MHz, medium every 0.5, short every 0.1. Labels every 2 MHz. Saved
  stations get a dot. The white needle is fixed in the middle; the scale moves.
- Input: drag sideways, mouse click (jumps the clicked spot to the needle), mouse wheel, arrow
  keys (±0.1), PageUp/PageDown (±1). `onSettle(tenths, how)` says which: `drag`, `click` or
  `step`. Only a `drag` snaps to a nearby saved station, so keys and the wheel can still fine-tune.
- **Built not to change station by accident** (listeners scroll past it on phones):
  `touch-action: pan-y` lets vertical scrolls through; a drag only starts after the pointer has
  moved 8 px more sideways than up or down; a finger tap does nothing.
- `show(t)` is ignored while the user is moving it (`active`), so polling doesn't fight the user.

---

## The watchdog

[`Watchdog.kt`](../app/src/main/kotlin/com/example/fmstreamer/service/Watchdog.kt) runs every
**20 s**. In order:

1. **No engine?** Try to bind again. This covers the engine process dying while Shizuku is still
   up.
2. **Radio switched off on purpose** (`radioWanted = false`): do nothing (reset the idle clock).
3. **No listener for 5 min:** turn the radio off.
4. **Started less than 20 s ago:** give it time.
5. **Audio not flowing:** no frame for 5 s, **or** sound level (`rms`) under 30 on 2 checks in a
   row. Then force-stop the stock FM app (it may have taken the tuner) and restart the radio.

Each check is in a try/catch, so one failure never stops the watchdog. Everything it does is
written to the log.

---

## Reaching the page from anywhere (Tailscale)

The web server listens only on the phone's Wi-Fi address and on 127.0.0.1, never on mobile
data: the mobile network's private address (`10.x.x.x`, behind the carrier's NAT) might be
reachable by other customers of the same carrier, and the home Wi-Fi needs no key. So without
Tailscale it can only be reached on the home Wi-Fi (or through a route into it). The two
listeners run separately (`StreamController.serve`), so Wi-Fi coming and going restarts only
the Wi-Fi one and doesn't cut off listeners who come through Tailscale. A listener that fails to
start (port taken, Wi-Fi address not usable yet) tries again every 5 s; only the first failure
is logged. When the home internet is down, the page must still be reachable
over the phone's mobile data. So the app runs **its own Tailscale node** inside its process:
Tailscale's embeddable Go library (`tsnet`), built with gomobile from
[`tsbridge/`](../tsbridge/tsbridge.go). It has its own network stack: no VPN permission, and it
doesn't take Android's one VPN slot.

```
listener's browser ─► https://your.domain ─► nginx on a tailnet server ─► tailnet ─► node in the app (port 80) ─► 127.0.0.1:<port>
```

- **Tailnet HTTP** (port 80): plain HTTP for devices in the tailnet, such as a reverse proxy on a
  server that gives the page its own domain. WireGuard already encrypts it. The Setup page shows
  the node's tailnet address to point the proxy at. The proxy needs `proxy_buffering off`, or
  nginx holds back the live audio.
- Each request goes to the app's web server on `127.0.0.1:<port>` with the listener's address
  in `X-Forwarded-For`: the last entry the proxy sent (the tailnet's devices are the owner's
  own), else the tailnet device itself. The app trusts that header only on loopback connections.
- **No Funnel.** An earlier build also opened a public Tailscale Funnel address. That setting is
  saved in the node's state and outlives the app, so the bridge clears it (`AllowFunnel`) each
  time the node starts.
- **Signing in** keeps strangers out; see below.
- **Network changes:** Android stops native code listing network interfaces (since Android 11),
  so `TailscaleNode` sends them from Java on every change of the default network, as the
  official Tailscale app does. That needs `ACCESS_NETWORK_STATE`.
- **Sign in and out:** the Setup page's Tailscale section shows "Sign in to Tailscale" (opens
  Tailscale's login page in the browser) or, once signed in, the account, the tailnet address
  and "Sign out" (asks first). Sign out removes the phone from the tailnet. The node's key is
  kept in `files/tailscale/`, so sign-in happens once. Turn off key expiry for the node in the
  admin console, or it signs out after 180 days.
- **Logs** are not uploaded to Tailscale (`TS_NO_LOGS_NO_SUPPORT`).
- The node runs while streaming runs (it's a job of `StreamController`).

---


### Signing in

The domain is public, so requests from the internet need a signed-in phone (`SignInGate`, the
first check in `WebApi.route`). They are told apart by where they arrive: the in-app Tailscale
node passes them to `127.0.0.1` (`Request.loopback`); the home Wi-Fi comes straight to the
phone's Wi-Fi address and needs no sign-in. Your own devices on the tailnet need it too.

1. The owner adds people on the **Users** page: a name and a password (the app suggests three
   short words and two digits, such as `mango-river-lamp-42`, about 30 random bits; at least 8
   characters). After adding, the app shows the details once, with **Share** (domain, username,
   password). The password isn't kept anywhere to show again.
2. Without a session: `/` and `/index.html` get `signin.html` (`401`, a form) and everything else
   `401 {"ok":false,"private":true}`. Only plain files are open: `/app.css`, `/app.js`,
   `/dial.js`, `/manifest.json`, `/icon.png`, `/signin.html`, `/signin.js`, `/fonts/…` (the
   sign-in page and the home-screen icon need them; the icon is fetched without cookies). The
   form is served at `/` itself, not by a redirect, so it works inside an iPhone home-screen app.
3. **Sign in:** `POST /login` with a form body `name=…&password=…` (never in the address, which
   the proxy logs). The name is matched trimmed and ignoring capitals. Right: `200 {"ok":true}`
   and the cookie `session=<token>; Max-Age=400 days; Path=/; HttpOnly; SameSite=Lax` (`Secure`
   when the proxy says `X-Forwarded-Proto: https`); the page loads again as the radio. Wrong:
   `401 {"ok":false}` after a 1 s pause, the same for an unknown name and a wrong password.
4. After that the browser sends the cookie with every request, the audio included. Each opened
   page sends the cookie again, so it doesn't run out, and notes when the phone was last seen
   (saved at most once an hour).
5. **New password** or **Remove** on the Users page ends all that person's sessions. Their
   cookies are refused from the next request, and an open stream from the internet ends at once
   (`WebApi.stream` watches `Users.sessions` for the session it was let in with). An open page
   gets `401` from `/status` and reloads into the sign-in page.
6. With nobody added, the page is closed to the internet.

**Storage** (`Users`, `files/users.json`, written atomically):
- Passwords: PBKDF2-HMAC-SHA256, 100,000 rounds, a random 16-byte salt per person. Hashing runs
  one at a time on `Dispatchers.Default`, so guessers can't load every core. An unknown name is
  hashed against a dummy salt, so it takes as long as a wrong password.
- Sessions: a random 32-byte token in the cookie; only its SHA-256 is stored, so the file alone
  signs no one in. At most 10 per person (the one unused longest goes). A session unused for
  400 days is dropped.
- Never logged: passwords, tokens, or the username typed in a failed sign-in. The event log
  notes sign-ins (username and device), each wrong try (address and device only), lockouts,
  adding, removing and new passwords.

**Wrong tries** (`SignInLimit`, checked before any hashing; a try counts when it starts):
- 5 tries in 15 minutes from one address pause sign-in from that address (`429 {"wait":<minutes>}`).
  The address is the last `X-Forwarded-For` entry from the proxy. A right password clears it.
- 50 tries in 15 minutes from all addresses together pause sign-in for everyone, against bots
  that spread over many addresses. Trade-off: while paused, even the right password is refused
  (the limit is checked before the password), so such a bot can stop new sign-ins for up to
  15 minutes at a time. Phones already signed in keep listening, and the home Wi-Fi needs no
  sign-in at all.

Every `session` cookie a browser sends is checked, so an old one beside a new one doesn't lock
it out. The Listening history shows the signed-in name next to the device.

## The listener app

`listener/` is a separate app for **listening**, for Android and iPhone. A browser tab in the
background gets cut off by the phone after 20 or 30 minutes; an app with a media service (Android)
or background audio (iOS) does not. It is its own Gradle project (Kotlin Multiplatform with
Compose Multiplatform); see [listener/README.md](../listener/README.md) for building it.

It uses the same HTTP API as the web page. Only its station details need something the page doesn't
use, the `details` part of `/status`; with an older radio app the rows
that come from it are left out:

- **Setting up:** the person types the radio's address. The app tries `GET /status`. A 200 means
  the home Wi-Fi (no sign-in); a 401 means it asks for a username and password and POSTs
  `/login`. It keeps the `session` cookie and sends it by hand with every request, the stream and
  the lock-screen picture. A fresh `Set-Cookie` on any answer replaces it. A 401 later (the person
  was removed, or the session ran out) goes back to the sign-in step.
- **While open or playing** it polls `/status` every 5 s, like the page.
- **The screen** is laid out like a media app, not a web page: a fixed top bar (with the radio
  phone's network and battery), a fixed player at the bottom (dial, previous, play/stop, next)
  and a scrolling station list between them. It looks the same playing or stopped. Radio
  problems (can't reach it, needs attention, earphones out) show as a red strip under the top
  bar; short news ("Turning the radio off…") shows above the player for a few seconds. On
  Android, Back on the sign-in step goes back to the address step.
- **Station details** (in the More menu) opens a sheet with the playing station's frequency, names,
  broadcast text, radio signal (words, dBm and five bars), sound level, stream format and the
  radio phone's network. It stays open when the phone is rotated or folded, and repeats the red
  strip's message, which it would cover.
- **Sound and visuals** (Android only, in the More menu, or tap the visual) opens a sheet with two
  settings, saved on the phone. Both work on the decoded sound inside the listener app, so each
  listener has their own and the radio app isn't involved:
  - **Volume levelling** (Off, Light, Medium, Heavy; Light at first). `audio/Leveller.kt` measures
    loudness (ITU-R BS.1770 weighting) and steers it toward −14 LUFS. It doesn't recognise ads or
    talk, only loud and quiet. It holds the sound for 0.2 s to see a jump coming, turns down fast
    and up slowly, leaves pauses alone, and a limiter keeps peaks at −1 dB or lower. With Off the
    samples pass through unchanged.
  - **The live visual** (LED bars, needle meters, tape strips or Off), under the station's name, or above
    the stations on wide screens too low for that.
    `audio/Analyser.kt` turns the levelled sound into 20 bands and left and right levels, 30 times
    a second. The sound is processed about half a second before it is heard, so `PlayerSound.kt`
    keeps each measurement with its place in the stream and the screen reads the one playing now.
    It measures only while a visual is on screen and the radio plays. With the phone's animations
    turned off the visual stays still, and the sheet says why.
  - **On the iPhone** both are missing: AVPlayer isn't set up to give the app the decoded sound of a live
    stream. `AudioPlayer.sound` is null there, and the screens leave both out.
- **Play, Stop, stations, the dial** work as on the page: Play POSTs `/radio/on` first if the
  radio is off; Stop stops here and POSTs `/radio/off`; a station change POSTs `/tune` (or
  `/next`, `/prev`) and reopens `/stream?mark=N`. Unlike the page there is only one player, so
  there is a short gap at a station change.
- **The players** (Media3 ExoPlayer in a `MediaSessionService` on Android, AVPlayer on iOS):
  - hold the Wi-Fi and CPU awake while playing (Android: `WAKE_MODE_NETWORK`);
  - show the station, song and `/art.png` on the lock screen, with play, pause, next and
    previous; next and previous POST `/next` and `/prev`;
  - treat pause as stop (the stream is closed, so the radio counts one listener less), and open
    the stream fresh on play, so old buffered audio never plays;
  - reconnect to plain `/stream` 2 s after an error or the stream ending (the radio phone ends a
    stream when it switches between Wi-Fi and mobile data); iOS also after 12 s with no sound,
    and after a phone call.
- **Its User-Agent** starts with "FM Listener app", which `DeviceName.kt` shows as "App" on the
  Users and Listening pages ("iPhone · App", "Android 16 · Pixel 9 · App").

---

## Saved data

All in the app's private storage (`/data/data/com.grad1e.fmstreamer/`):

| Where | Keys |
|---|---|
| `shared_prefs/settings.xml` | `port`, `enabled`, `radioWanted` |
| `shared_prefs/data_use.xml` | `day`, `mobile`, `wifi`: today's data use per network in bytes (saved every 30 s; starts again on a new day). `history`: JSON `{"yyyy-MM-dd": [mobile, wifi]}` for finished days, last 30 days |
| `shared_prefs/stations.xml` | `list` (comma-separated frequencies, in display order), `labels` (JSON: custom names), `names` (JSON: learned RDS names), `current` |
| `files/watchdog.log` | One line per event, with a timestamp |
| `files/listens.jsonl` | Listening history, one JSON object per listen: `start`, `end` (epoch ms), `device`, `address`, `stations`, `user` (the signed-in name; null on the home Wi-Fi) |
| `files/users.json` | People who may listen from the internet: `id`, `name`, `created`, `salt`, `hash`, `iterations` (the password hash; see [Signing in](#signing-in)), `sessions` (`id`: SHA-256 of the cookie's token, `created`, `lastSeen`, `device`) |
| `files/tailscale/` | The Tailscale node's state (its key and login) and its log state |

A station's display name is its custom label, else its learned RDS name, else none (the page
shows "FM 93.5").

---

## Threading and coroutine rules

The app side is coroutine-based. The rules it follows:

- **Clear owners.** `StreamService.lifecycleScope` owns `StreamController.run()`. `run()` owns
  every job inside a `supervisorScope`, so one job failing doesn't take the others down.
  Failures reach a `CoroutineExceptionHandler` that logs "internal error".
- **Blocking I/O ignores cancellation.** `ServerSocket.accept()`, socket reads and pipe reads
  don't notice a cancelled coroutine. `closeOnCancel(resource)` closes the resource the moment
  cancellation happens, which makes the blocked call throw and the coroutine finish. Without
  it, Stop would leave the port open and the encoder stuck.
- **Always rethrow `CancellationException`** when catching broad exceptions.
- **Binder calls go to `Dispatchers.IO`** (`RadioController.io { }`), never the main thread.
- **One radio command at a time:** `RadioController` holds a `Mutex`.
- **Runs never overlap:** `AppContainer.runLock` is held by `run()` through its teardown.
- **State is `StateFlow` everywhere.** The UI collects with `collectAsStateWithLifecycle`.

The engine (`FmEngine`) is different: plain Java threads (`fm-capture`) and `synchronized(lock)`,
since it's a bare binder service in another process.

---

## Device-specific parts

These are what make it work **on this Unisoc phone**. Another chipset (Qualcomm, MediaTek)
would need these lines changed. Everything else is generic.

1. **FM audio path:** `android.media.UnisocAudioManager.setDeviceConnectionStateForFM(0x100000, on, "", "")`,
   called by reflection.
2. **Audio parameters:** `FM_mute=0`, then `fm_record=1`. Without `fm_record=1` the recording is
   silent.
3. **Recording source 1998** (`RADIO_TUNER`).
4. **Tuner sessions must have audio** (`openTuner(..., withAudio = true, ...)`), a HAL 2.0
   requirement.
5. **Scan mutes the chip.** `getDynamicProgramList` makes the HAL mute for its sweep and leave
   it muted. `scan()` then tunes to each station found to measure it (about 0.7 s each), and starts
   no new measurement after 4 s, because every other radio command waits until the scan ends:
   stations not reached are listed without a signal. It sends silence meanwhile so listeners don't hear bits of other stations, and ends with
   `stop()` + `start(khz)`. The pipe stays open, so listeners only hear a gap.
6. **Signal strength:** the vendor parameter `rssi`, see [Gotchas](#gotchas-learned-the-hard-way).
7. **The stock FM app** (`com.android.fmradio`) grabs the tuner and audio path if opened. The
   app force-stops it when the engine connects and before each watchdog restart.

The sequence was found by watching the stock FM app (see `experiments/direct-fm/`).

---

## Build, install, debug

```bash
tsbridge/build.sh
```

```bash
./gradlew assembleRelease
```

`tsbridge/build.sh` builds the Tailscale node into `app/libs/tsbridge.aar` (about 40 s). It needs
Go, gomobile and gobind (`go install golang.org/x/mobile/cmd/gomobile@latest
golang.org/x/mobile/cmd/gobind@latest`) and an Android NDK. Run it once, and again after
changing anything in `tsbridge/`.

```bash
adb install-multiple -r app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/baselineProfiles/0/app-release.dm
```

The release build is the one to run on the phone. It is shrunk with R8, carries the Compose
libraries' baseline profiles, and the `.dm` file makes Android compile it ahead of time at
install (the `0` folder is for Android 12 and newer; `1` is for Android 9 to 11). A debug build
runs uncompiled: on the test phone each page took 100 to 300 ms to open and every animation frame
was about three times over budget. The release build is signed with the local debug key
(`~/.android/debug.keystore`), so it installs over a debug build and back without losing the
app's data. `app/proguard-rules.pro` keeps `FmEngine` (Shizuku starts it by class name) and
ignores the hidden radio classes from `:radio-stubs`.

The debug build (`./gradlew assembleDebug`, then `adb install -r
app/build/outputs/apk/debug/app-debug.apk`) is still useful for one thing: `run-as` below only
works on a debuggable build.

Before installing: check nobody is listening (`curl http://<phone-ip>:8000/status` and look at
`listeners`). Installing restarts the app and the engine (`MY_PACKAGE_REPLACED` starts the
service again).

Useful commands:

```bash
adb logcat -s FmEngine AacEncoder EngineConnection HttpServer
```

These two need the debug build:

```bash
adb shell run-as com.grad1e.fmstreamer tail -50 files/watchdog.log
```

```bash
adb shell run-as com.grad1e.fmstreamer cat files/listens.jsonl
```

```bash
curl -s http://<phone-ip>:8000/status
```

```bash
adb shell dumpsys batterystats | grep -A40 "Estimated power use"
```

The engine logs `capture rms=… khz=… ps=…` every 5 s. `rms` near 0 means silence.

**Measured power use** (Nov 2026): about 42 mAh per hour while streaming (app + engine
together), under 1% of the battery per hour. With the radio off it's close to zero.

---

## Gotchas learned the hard way

- **The engine runs old code after an update** unless the user-service `version` changes. That's
  why it's tied to `lastUpdateTime`.
- **Unbinding with `remove = true` raced a fast restart** and left the app with no engine.
- **`LiveBuffer.get` used to busy-spin** when the buffer was empty; it now waits on `nextFrame`.
- **Stop didn't free the port** until `closeOnCancel` closed the `ServerSocket`.
- **Silence isn't an error.** The recorder keeps producing buffers of zeros when the radio path
  is gone, so the watchdog checks loudness, not just that frames arrive.
- **The dial jumped back** to the old frequency after a drag, because the page redrew from a
  stale `/status` during the tune. `dialTarget` holds the chosen frequency until the tune ends.
- **The dial changed station when people scrolled past it** (`touch-action: none` plus
  tap-to-tune). Now scrolls pass through and only a sideways drag tunes.
- **The page said "Playing" after a failed station change,** because it swapped players without
  checking that the new one had started. `waitPlaying` now reports failure.
- **The play button squashed into an oval** at 320 px wide (Android's large display size).
  The round buttons don't shrink, and are sized with `clamp()`.
- **Earphones are the antenna.** Unplugging them kills reception. The page warns, and reconnects
  6 s after they're back.
- **The standard signal strength is fake.** This phone's radio service (it names itself "AM/FM radio
  mock") reports 0 for the tuned station on every frequency, even empty ones, and a fixed 80 for
  every station in its scan list. The real value comes from the vendor parameter `rssi`
  (`RadioTuner.getParameters`): dBm without the minus sign, about 62 to 71 on good stations and 91
  to 99 on empty frequencies. A reading takes about half a second, and now and then hangs for 4 s
  and fails, so the engine takes it on its own thread, a second after a station change and then every
  15 s, and `status()` returns the last one (nothing after three failures in a row). With the earphones unplugged a good station drops to
  about -115 dBm. `snr` also answers but jumps around too much to use. Some stations switch off late
  at night and then measure like an empty frequency; the phone's own sweep may then leave them out
  of the scan, and if it does find them the scan says "Very weak now". The driver has no forced
  mono, AF, stereo flag, PI or PTY. Left and right also differ on empty frequencies (noise), so the
  sound can't tell stereo from mono either.
- **The battery charge counter on this phone reads `1`,** so battery-stats power numbers are
  estimates.
- **tsnet panicked at start** ("no safe place found to store log state"): it finds no log
  folder on Android by itself. `TS_LOGS_DIR` now points into `files/tailscale/logs`.
- **Funnel needs a fix on Android** (not used now): Tailscale leaves its LocalAPI certificate
  route out of Android builds (`ipn/localapi/cert.go` is `!android`), so Funnel visitors get a
  TLS error. Registering the route with `localapi.Register("cert/", …)` and calling
  `LocalBackend().GetCertPEMWithValidity` fixed it.
- **Traffic counters count loopback.** `TrafficStats.getUidTxBytes` and, on this phone,
  `getTotalTxBytes` include the hop from the web server to the in-app Tailscale proxy on
  127.0.0.1. The data meter takes `getTxBytes("lo")` and `getRxBytes("lo")` off the totals.
- **128 kbps stuttered over 4G** (about 112 kbps got through), hence 64 kbps on mobile data, as
  HE-AAC so the sound keeps its high frequencies.
