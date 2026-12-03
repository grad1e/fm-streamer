# Plan: a public link that works without home Wi-Fi

> **Outcome:** built and tested, then Funnel was dropped. The page now gets its domain from a
> reverse proxy on a server in the tailnet, which reaches the app's node over the tailnet (see
> ARCHITECTURE.md, "Reaching the page from anywhere"). The rest of this plan is kept for
> reference.

**Status:** done. Built and tested; Funnel was later dropped (see the outcome above).

## Why

The listeners open the page through a public link. Today that link depends on the home
router: when the home internet went down for about 20 hours, the page could not be reached,
even though the phone has a 4G SIM and the radio kept working.

The listeners' phones don't have Tailscale and won't get it. So the link must stay a public
web address (no app, no login), and it must be served from the phone itself so it works over
4G when the home internet is down.

## The approach: Tailscale built into the app

The official Tailscale Android app is a client. As far as we could find, it can't host Serve
or Funnel, so it can't give the phone a public link. Tailscale's embeddable library (`tsnet`,
written in Go) can.

- The app runs its own small Tailscale node (for example `fm-radio`). It uses its own network
  stack, so it needs no VPN permission and doesn't take Android's one VPN slot.
- The node opens a **Funnel**: a public address `https://fm-radio.<tailnet>.ts.net`.
- Funnel requests go to the existing web server at `127.0.0.1:8000`.
- The node uses whichever network the phone is on (Wi-Fi or 4G), so the link survives the
  home router going down.

### How Funnel works

1. The public name `fm-radio.<tailnet>.ts.net` points to Tailscale's relay servers, not to the
   phone.
2. The relay passes the encrypted connection through the tailnet to the phone.
3. The phone decrypts it with a Let's Encrypt certificate that Tailscale gets for it, then
   hands the request to the app's web server.
4. Funnel needs MagicDNS and HTTPS turned on for the tailnet, and the `funnel` attribute for
   the node in the access rules. Public ports are limited to 443, 8443 and 10000.

### Options we turned down

| Option | Why not |
|---|---|
| Official Tailscale app on the phone | Can't host Funnel (as far as we found), and the listeners won't install Tailscale |
| Funnel on the router (today) | Goes down with the home internet |
| Funnel on a cloud server | One more machine to pay for and keep running |
| Third-party Android apps that claim Serve and Funnel (tailscaled on F-Droid, TailSocks) | Maintenance and security not checked |

## Steps

| # | Step | Estimate |
|---|---|---|
| 1 | **Spike on the phone.** Install Go (`brew install go`) and gomobile; the NDK is already installed. Build a minimal tsnet node with Funnel and run it on the phone with Wi-Fi off. | 2–3 h |
| 2 | **Go bridge.** Starts the node, opens Funnel on 443, proxies to `127.0.0.1:8000`. Built as an AAR for arm64 only. | 2 h |
| 3 | **App side.** A `TailscaleNode` created in `AppContainer`, started by `StreamController`, with a status `StateFlow`. Home shows "needs sign-in", "connecting" or "public link working". The watchdog restarts the node if it stops. | 3 h |
| 4 | **Sign-in.** A "Sign in to Tailscale" button opens Tailscale's login page; the owner signs in. The node's state is kept in the app's files, so this happens once. | 1 h |
| 5 | **Mobile data.** Home shows when the phone is on 4G. A setting drops the stream to 64 kbps on mobile data. | 1 h |
| 6 | **Docs and a real test.** Update ARCHITECTURE.md. Turn Wi-Fi off on the phone and play the link from another phone over 4G. | 1 h |

About 1.5 days in total.

**Stop after step 1 if it fails.** The main risk: Android 11 and later stop apps from
listing network interfaces, which Tailscale's network monitor relies on. The official
Tailscale app works around this; tsnet inside our app may need the same workaround. If the
spike can't get a working Funnel over 4G, decide again before building more.

## What the owner does (not the app, not an agent)

1. In the Tailscale admin console: turn on MagicDNS and HTTPS, and add the `funnel` attribute
   for the new node in the access rules.
2. Turn off key expiry for the new node, or it signs out after 180 days.
3. On the phone: turn on switching to mobile data when Wi-Fi has no internet. Without it the
   phone may stay on a Wi-Fi network that has no internet.
4. Send the listeners the new link once. Then the router's Funnel can be turned off.

## Known limits

- **Mobile data use.** 128 kbps is about 58 MB per listener per hour: about 5 GB a month for
  one listener at 3 hours a day. 64 kbps halves it.
- **Shizuku needs Wi-Fi to start.** It's started over wireless debugging. A running Shizuku
  should keep running when Wi-Fi drops (not tested). If the phone restarts while Wi-Fi is
  down, the page is reachable but there is no radio until Wi-Fi is back.
- **APK size.** About 15–20 MB more (arm64 only).
- **Security updates.** Tailscale fixes reach the app only when it is rebuilt.

## Open decision

The link is public and the page has no password: anyone with the link can listen and change
the station. A hard-to-guess path (`/r/<random>/`) would cost about an hour. Decide before
sharing the new link.
