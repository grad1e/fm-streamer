# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

- **The owner (operator).** One person who set up an old phone as a home FM streamer for their
  parents. They open the app screen occasionally, on the phone itself, to check that the radio
  is on air, see who is listening, or fix something (Shizuku stopped, earphones unplugged,
  battery). They are technical: they built and installed the app.
- **The listeners** (the owner's parents) never see the app screen. They use the web page in
  `app/src/main/assets/web/`, a separate surface with its own design.
- Anyone who forks the repository later is a secondary reader of the code, not a design target
  for the app screen.

## Product Purpose

Turn an old Android phone with a built-in FM tuner into a radio station that family members
can listen to from any browser. The phone tunes and records FM, encodes it to AAC and serves a
simple web page on the home network.

The app screen exists so the owner can confirm at a glance that it is healthy and fix it when
it is not. Success: opening the app answers "is it on air, who is listening, is anything
broken" in one look, and every fix is one tap away.

## Positioning

It runs the phone's own FM hardware as the adb shell user through Shizuku, without root, and
looks after itself (silence restart, idle-off, restart after reboot). The app is a console for
a device that mostly runs unattended, not a radio player.

## Operating Context

- The phone sits plugged in, often with the screen off, with wired earphones as the antenna.
- The owner picks it up now and then; sessions are short.
- First setup happens once: install, start Shizuku, allow it, unrestricted battery,
  notifications, scan and save stations.
- During normal running, the owner checks: on air or not, the current station and song,
  listeners now, the listening history, the web address, recent events in the log.

## Capabilities and Constraints

Everything the current screen does must keep working:

- Start / stop streaming (foreground service); on-air status, station, song, listener count.
- Web address(es) and port editing.
- Shizuku status with open, allow, retry and install actions.
- Device checks: earphones (antenna), unrestricted battery, notifications, each with a fix.
- Stations: list, rename, reorder, remove, add by frequency, scan.
- Listening history (who, when, how long, device, IP, stations; 30 days).
- Event log.

Constraints:

- Jetpack Compose with Material 3, following the code rules in AGENTS.md (stateless cards with
  hoisted callbacks and a `modifier` parameter, `collectAsStateWithLifecycle`).
- Four pages (Home, Listening, Stations, Setup) on a bottom navigation bar; no navigation
  library.
- The web page is out of scope for app-screen work and must not change with it.
- The app must not change phone system settings; checks only link to the system screens.

## Brand Commitments

- Name: "FM Streamer".
- None visual. The owner has made no binding visual commitment for the app screen (it does not
  have to match the web page).

## Evidence on Hand

- Real data on the device: saved stations (for example MANGO 91.9, RED 93.5, CLUB 94.3), live
  listening history, the event log.
- No logo or icon assets beyond the default launcher icon.

## Product Principles

1. Health first: the screen's top answers "is it working" before anything else.
2. Problems are loud, fine is quiet: a healthy setup collapses to a calm summary; a broken
   check takes over with its fix.
3. One tap to fix: every problem shows the action that solves it.
4. Setup folds away: first-run steps stay reachable but out of the way once done.
5. Honest status: show what the system is actually doing, never an optimistic guess.
