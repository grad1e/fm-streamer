# Plan: internet radio stations

**Status:** planned, not started. The [public link plan](tailscale-funnel.md) it waited for is done.

## Why

To add Malayalam and Hindi stations that FM can't receive here.

## Where the stations come from

[Radio Browser](https://www.radio-browser.info/) is a free, open directory of internet radio
stations. It needs no API key or account. A check found 79 working Malayalam stations
(including AIR Malayalam and AIR Kozhikode) and 303 working Hindi stations, mostly MP3 or AAC
at 48–128 kbps.

The directory is free, but each stream belongs to its broadcaster. Stream addresses change
and some stations go offline. AIR (Prasar Bharati's own streams) is the most dependable for
Malayalam.

## The approach: the phone relays the stream

The phone downloads the internet station, decodes it to PCM, and feeds it into the same
`AacEncoder`, `LiveBuffer` and `/stream` that FM uses.

Why not let the page play the internet address directly:

- The page's player, the gap-free station switch ("mark") and the listening history keep
  working unchanged.
- An https page (such as a Funnel link) blocks plain-http streams; relaying avoids that.
- One download serves every listener.
- Internet stations don't need Shizuku, so they keep playing when Shizuku is down.

## Steps

| # | Step | Estimate |
|---|---|---|
| 1 | **Internet audio source.** `MediaExtractor` + `MediaCodec` decode MP3/AAC to PCM. Convert mono to stereo and resample to 44.1 kHz, then feed `AacEncoder`. Measure the sound level app-side for the watchdog. Skip HLS (`.m3u8`) streams at first. | 1.5 h |
| 2 | **Station list.** A saved station is either FM (a frequency) or internet (a Radio Browser station ID plus the stream address). | 45 min |
| 3 | **Switching and watchdog.** `RadioController` turns FM off when an internet station plays, and the other way round. The watchdog reconnects an internet stream that stops or goes silent. If a stream fails, look up its current address on Radio Browser by station ID. | 1.5 h |
| 4 | **App screen.** On the Stations page, "Add internet station": search Radio Browser, with Malayalam and Hindi buttons. Show only working MP3 and AAC streams. | 1.5 h |
| 5 | **Web page.** List internet stations as buttons. The dial is for FM only. With no frequency, show the station name. Needs the owner's OK, because it changes the page. | 45 min |
| 6 | **Docs and a test.** Update ARCHITECTURE.md. Test on the phone with AIR Malayalam. | 45 min |

About 6–7 hours in total.

## Things to know

- **Data use:** a 96 kbps station is about 43 MB per hour of download, on top of what the
  listeners use.
- **The page must change** (step 5). While an internet station plays, `/status` has no
  frequency, and the current page expects one.
