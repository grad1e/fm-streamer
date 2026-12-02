---
version: 1
slug: "app-src-main-assets-web"
primary_target: "app/src/main/assets/web"
related_targets: ["app/src/main/kotlin/com/example/fmstreamer/web"]
---

# Listener web page

Scope: the listening page in `app/src/main/assets/web`, plus the lock-screen artwork the phone
renders for it (`web/Artwork.kt`). Mode: Operate.
Not in scope: the Android app screen.

Audience and job: family members (parents, on an iPhone 13; Daryl on an iPhone 11 Pro Max),
mostly from the home-screen icon, sometimes from the lock screen. Job: start the radio, change
station, stop. Plain words only; no technical terms or numbers that need explaining. All
existing functions stay: play/stop (turns the radio on/off), previous/next, the tuning dial with
snapping, the station list, "Back to …" between stations, "Sound not working?", every hint.

## Direction contract

THESIS: A railway departure board. The playing frequency is the big split-flap row; the station
name sits under it; the saved stations are the board's rows. Refuses the category default of a
square artwork tile over a plain list.

OWN-WORLD: Matte black board (#111), flap tiles a step lighter with a hairline split, white
painted letters, amber row lamps and amber frequencies (#F5A300), a muted red only for problems.
Barlow Condensed for the board's letters and numbers, Barlow for sentences. Dark only: the board
is the world in every light (the scene is a phone in the hand, indoors).

STORY: They open the icon, read the big flaps (91.9) and MANGO under them, tap the amber play
button, and hear it. To change, they tap a row; the flaps flip to the new frequency once the new
sound starts. The lock screen shows the same board: frequency on flaps, the station name.

FIRST VIEWPORT: a thin top line: "Radio", network (Wi-Fi / Mobile data icon and word) and the
phone's battery. The flap row with the frequency, the station name, the song. The tuning strip.
Previous, the big amber play/stop, next. The hint line. Then the board rows start.

FORM: Station Board, the split-flap concourse challenger, chosen with the steer "swap the fm
frequency with the big station name"; catalog signals-instruments-split-flap-concourse,
seed:3a8079ad990c8d7f. Signature move: the frequency flips flap by flap on a station change,
and the lock-screen artwork is the same flap board.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the
verdict, DESIGN.md, and every shipping raster carrying its provenance.
