# FM Streamer

Turn an old Android phone with an FM radio into a radio station you can listen to from any
browser, at home or anywhere else.

The phone tunes the FM radio, records it, and serves a simple web page. Open the page on another
phone or computer, press play, and hear the radio. The page also lets you change station, tune
with a dial, and turn the radio off.

<p align="center">
  <img src="docs/images/web-page-start.png" alt="The web page before playing: 102.3 on split-flap tiles with the station name, an unlit row of LED bars, the station list, and at the bottom a tuning strip and a big amber play button" width="300">
  &nbsp;
  <img src="docs/images/web-page-playing.png" alt="The web page while playing: the LED bars move with the sound, the song name is below them, and the station is lit as playing in the list" width="300">
</p>

The app on the phone is a small console for whoever looks after it. Home answers "is it on air,
is anything broken" at a glance, and the listening history, stations and setup each have their
own page.

<p align="center">
  <img src="docs/images/app-home.png" alt="The app's Home page: an ON AIR tag, a big 91.9 MHz, the station and song, 2 listening now, 1 h 20 m listened today, 66% charging, a Stop streaming button and All checks fine" width="200">
  &nbsp;
  <img src="docs/images/app-problem.png" alt="Home with problems: a red band saying Shizuku isn't running, with an Open button, and Earphones unplugged; the tag says NO RADIO" width="200">
  &nbsp;
  <img src="docs/images/app-listening.png" alt="The Listening page: a calendar of the last 30 days with each day shaded by how long the family listened, today's listening time and data use, and today's listens with name, device, IP address and stations" width="200">
  &nbsp;
  <img src="docs/images/app-stations.png" alt="The Stations page: saved stations with drag handles, a Scan for stations button and a box to type a frequency" width="200">
  &nbsp;
  <img src="docs/images/app-users.png" alt="The Users page: three people with the phone they signed in on and when they last opened the page, a saffron Listening tag on the one listening now, an Add a person row and the domain field" width="200">
</p>

## Features

- **Live FM in the browser.** AAC audio, playable in any modern browser.
  - 128 kbps on Wi-Fi.
  - HE-AAC at 64 kbps when the phone is on mobile data, about half the data with the same
    sound range.
- **Lock-screen controls.** The station name and the frequency on split-flap tiles show on
  the lock screen and in Control Center on an iPhone. Some Android phones (such as vivo) don't
  show lock-screen controls for any browser tab.
- **Listen from anywhere, kept private.** The app runs its own [Tailscale](https://tailscale.com/)
  node, so the page can be reached outside home, even when the phone's Wi-Fi is down and it is on
  mobile data. Each person **signs in** with their own username and password, once on each phone.
  You add and remove people on the app's Users page.
- **Station list.** Scan for stations or add them by frequency, then rename them and drag to
  reorder them in the app. Station names and song titles come from RDS when the station sends
  them.
- **An app for listening,** for Android and iPhone, in [`listener/`](listener/README.md). It
  looks like the web page but keeps playing in the background, where phones cut off a browser
  tab after 20 or 30 minutes. It has lock-screen controls and layouts for tablets and foldables.
- **Tuning dial.** Slide it sideways, or use the mouse or arrow keys, to pick any frequency. It
  lands on a saved station when you stop close to one, ignores page scrolls and stray taps, and
  offers a one-tap way back if you end up between stations.
- **Gap-free station changes.** The old station keeps playing until the new one starts, and
  the page only says "Playing" once there is sound.
- **Volume levelling and moving visuals** on the web page, for computers and Android phones.
  Levelling evens out quiet talk and loud ads. The visuals are LED bars, needle meters and tape
  strips, and a tap fills the screen with them. Each listener chooses for their own device.
- **Made for non-technical listeners.** A dark page styled like a railway departure board: one
  big button, plain-language status messages and large touch targets. It can be added to the
  home screen like an app.
- **Looks after itself.**
  - Restarts the radio if the sound stops.
  - Turns the radio off after 5 minutes with nobody listening, and back on when someone
    connects.
  - Starts again after the phone reboots.
- **Works with the screen off.** Holds a wake lock only while the radio is on (about 42 mAh per
  hour while streaming on the test phone).
- **Shows the phone's battery and network** (Wi-Fi or mobile) on the web page, so someone
  notices before it runs flat.
- **Listening history** in the app: a calendar of the last 30 days shaded by how long the family
  listened. For each listen it shows when it started, how long it lasted, the device (such as
  "iPhone · Safari"), its IP address and the stations heard, plus each day's mobile data and
  Wi-Fi use. Kept on the phone for 30 days.
- **An app screen that shows problems first.** Home shows whether it's on air, who is listening,
  the battery and today's data use. Anything broken (Shizuku stopped, earphones unplugged,
  battery settings) takes over the top with a one-tap fix. Light and dark themes.

## Requirements

- **An Android phone with a built-in FM radio.** It has been tested on a Moto g04s (Unisoc
  chipset, Android 14). Other Unisoc phones may work. Qualcomm and MediaTek phones need changes
  (see [Other phones](#other-phones)).
- **Wired earphones** plugged into the phone. They are the FM antenna.
- **[Shizuku](https://shizuku.rikka.app/)**, installed and running. Android doesn't let normal
  apps use the FM tuner, but the adb shell user can, and Shizuku lets this app run its radio code
  as that user.
- **Wi-Fi**, so listeners can reach the phone. Mobile data works as a backup for listeners who
  come through Tailscale.
- **For listening outside home:** a Tailscale account, and a server in your tailnet with a
  reverse proxy (such as nginx) if you want the page on your own domain.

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

1. On the app's **Setup** page, tap **Sign in to Tailscale**. The phone joins your tailnet, and
   Setup shows its tailnet address.
2. In the Tailscale admin console, turn off key expiry for the phone, or it signs out after
   180 days.
3. Point a reverse proxy on a server in your tailnet at the phone's tailnet address (port 80)
   to give the page its own domain. With nginx, set `proxy_buffering off`, or it holds back the
   live audio.
4. On the app's **Users** page, type in the domain, then add a person. The app suggests an
   easy password. Tap **Share** to send them the address, their username and the password.
5. They open the address and sign in once. The phone stays signed in as long as the page is
   opened at least once every 400 days.

From the internet, the page asks to sign in first. On the home Wi-Fi, nobody needs to sign in.
**New password** or **Remove** on the Users page signs that person out of all their phones at
once. Wrong passwords are limited: 5 wrong tries from one address pause sign-in there for
15 minutes. The details are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#signing-in).

## Building

You need:
- JDK 17+ and the Android SDK.
- For the in-app Tailscale node: Go, [gomobile](https://pkg.go.dev/golang.org/x/mobile/cmd/gomobile)
  and the Android NDK.

Build the Tailscale node once (and again after changing `tsbridge/`). It writes
`app/libs/tsbridge.aar`.

```bash
tsbridge/build.sh
```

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
                                                                                                    └─► in-app Tailscale node ─► browsers outside home
```

The web page is plain HTML, CSS and JavaScript in `app/src/main/assets/web/`. The app screen is
Jetpack Compose.

The full guide is [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). It covers the two processes,
the audio pipeline, every file, the HTTP API, the watchdog, Tailscale, signing in and the
phone-specific parts.

## Other phones

Only `app/src/main/kotlin/com/example/fmstreamer/radio/FmEngine.kt` is specific to Unisoc
phones:

- It switches on the FM audio path with `UnisocAudioManager`.
- It sets `fm_record=1`.
- It records from audio source 1998.

Another chipset needs its own way of doing these three things. Ports are welcome.

## Limits

- One station at a time (the phone has one tuner).
- Built for a handful of listeners (a family), not for public broadcasting.
- Uses hidden Android APIs, so an Android update could break it.
- On an iPhone, a station change takes about 4–5 seconds before sound starts, because Safari
  buffers the stream first (mostly; the server adds little).

## License

[MIT](LICENSE)
