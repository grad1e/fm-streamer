# FM Streamer

Turn an old Android phone with an FM radio into a radio station you can listen to from any
browser.

The phone tunes the FM radio, records it, and serves a simple web page. Open the page on another
phone or computer, press play, and hear the radio. The page also lets you change station, tune
with a dial, and turn the radio off.

<p align="center">
  <img src="docs/images/web-page-light.png" alt="The web page in light mode: station name, a big 91.9 MHz, a tuning dial, play controls and a grid of stations" width="300">
  &nbsp;
  <img src="docs/images/web-page-dark.png" alt="The same page in dark mode" width="300">
</p>

The app on the phone is a small console for whoever looks after it. Home answers "is it on air,
is anything broken" at a glance, and the listening history, stations and setup each have their
own page.

<p align="center">
  <img src="docs/images/app-home.png" alt="The app's Home page: an ON AIR tag, a big 91.9 MHz, the station and song, 2 listening now, 1 h 20 m listened today, 66% charging, a Stop streaming button and All checks fine" width="200">
  &nbsp;
  <img src="docs/images/app-problem.png" alt="Home with problems: a red band saying Shizuku isn't running, with an Open button, and Earphones unplugged; the tag says NO RADIO" width="200">
  &nbsp;
  <img src="docs/images/app-listening.png" alt="The Listening page: a calendar of the last 30 days with each day shaded by how long the family listened, and today's listens below with device, IP address and stations" width="200">
  &nbsp;
  <img src="docs/images/app-home-dark.png" alt="Home in dark mode" width="200">
</p>

## Features

- **Live FM in the browser.** AAC audio at 128 kbps, playable in any modern browser, with
  lock-screen controls.
- **Station list.** Scan for stations or add them by frequency, then rename and reorder them in
  the app. Station names and song titles come from RDS when the station sends them.
- **Tuning dial.** Slide it sideways, or use the mouse or arrow keys, to pick any frequency. It
  lands on a saved station when you stop close to one, ignores page scrolls and stray taps, and
  offers a one-tap way back if you end up between stations.
- **Gap-free station changes.** The old station keeps playing until the new one starts, and
  the page only says "Playing" once there is sound.
- **Made for non-technical listeners.** One big button, plain-language status messages, large
  touch targets that stay round on small screens, light and dark themes.
- **Looks after itself.**
  - Restarts the radio if the sound stops.
  - Turns the radio off after 5 minutes with nobody listening, and back on when someone
    connects.
  - Starts again after the phone reboots.
- **Works with the screen off.** Holds a wake lock only while the radio is on (about 42 mAh per
  hour while streaming on the test phone).
- **Shows the phone's battery** on the web page, so someone notices before it runs flat.
- **Listening history** in the app: a calendar of the last 30 days shaded by how long the family
  listened, and for each listen when it started, how long it lasted, the device (such as
  "iPhone · Safari"), its IP address and the stations heard. Kept on the phone for 30 days.
- **An app screen that shows problems first.** Home shows whether it's on air, who is listening
  and the battery. Anything broken (Shizuku stopped, earphones unplugged, battery settings) takes
  over the top with a one-tap fix. Light and dark themes.

## Requirements

- **An Android phone with a built-in FM radio.** It has been tested on a Moto g04s (Unisoc
  chipset, Android 14). Other Unisoc phones may work. Qualcomm and MediaTek phones need changes
  (see [Other phones](#other-phones)).
- **Wired earphones** plugged into the phone. They are the FM antenna.
- **[Shizuku](https://shizuku.rikka.app/)**, installed and running. Android doesn't let normal
  apps use the FM tuner, but the adb shell user can, and Shizuku lets this app run its radio code
  as that user.
- Wi-Fi. The listeners need to reach the phone over the network.

## Setup

1. Build and install the app (see [Building](#building)).
2. Install Shizuku and start it, using wireless debugging (see Shizuku's own guide).
3. Open FM Streamer. On **Home**, tap **Allow** next to Shizuku, then **Start streaming**.
4. Plug in wired earphones.
5. On the app's **Stations** page, tap **Scan for stations** and add the stations you want.
6. On another device on the same network, open `http://<phone-ip>:8000`. The app's **Setup**
   page shows the address.

The checks on Home also ask you to set the phone's battery usage to **unrestricted** for this
app and to allow notifications. Both keep it running in the background.

**After a reboot**, the app starts on its own but has no radio until Shizuku is running again.
Shizuku versions that start on boot fix this.

### Listening from outside home

The page is only on your local network. To reach it from elsewhere, put it behind something like
[Tailscale](https://tailscale.com/) (Serve or Funnel) or a reverse proxy. The app doesn't
handle this itself.

## Building

You need JDK 17+ and the Android SDK.

```bash
./gradlew assembleRelease
```

```bash
adb install-multiple -r app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/baselineProfiles/0/app-release.dm
```

The release build is shrunk and compiled ahead of time, so the app screen is quicker than a
debug build. It is signed with your local Android debug key, so it is for your own phone, not
for a store.

## How it works

```
FM tuner ─► recorder (runs as the shell user via Shizuku) ─► pipe ─► AAC encoder ─► 10 s buffer ─► HTTP ─► browsers
```

The web page is plain HTML, CSS and JavaScript in `app/src/main/assets/web/`. The app screen is
Jetpack Compose.

The full guide is [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). It covers the two processes,
the audio pipeline, every file, the HTTP API, the watchdog and the phone-specific parts.

## Other phones

Only `app/src/main/kotlin/com/example/fmstreamer/radio/FmEngine.kt` is specific to Unisoc
phones:

- It switches on the FM audio path with `UnisocAudioManager`.
- It sets `fm_record=1`.
- It records from audio source 1998.

Another chipset needs its own way of doing these three things. Ports are welcome.

## Limits

- One station at a time (the phone has one tuner).
- Built for a handful of listeners on a home network, not for public broadcasting.
- Uses hidden Android APIs, so an Android update could break it.

## License

[MIT](LICENSE)
