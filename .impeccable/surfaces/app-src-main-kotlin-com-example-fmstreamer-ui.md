---
version: 1
slug: "app-src-main-kotlin-com-example-fmstreamer-ui"
primary_target: "app/src/main/kotlin/com/example/fmstreamer/ui"
related_targets: []
---

# App screen (Android, Jetpack Compose)

Scope: the single app screen in `app/src/main/kotlin/com/example/fmstreamer/ui`. Mode: Operate.
Not in scope: the listener web page (`app/src/main/assets/web`).

Audience and job: the owner, occasionally, on the phone itself: is it on air, who is listening,
is anything broken, and the fix in one tap. All existing functions stay (see PRODUCT.md).

## Direction contract

THESIS: The station's health read like today's leaf on a Malayalam wall calendar: one huge
numeral (the frequency) carries the screen, and the last 30 days of listening are a month grid.
Refuses the category default of stacked tonal cards with icon-title-text rows.

OWN-WORLD: Calendar paper ground, numeral black, almanac red only for problems and Sundays,
saffron for on-air and listening days. Barlow Condensed numerals, Roboto for everything else.
Hairline rules divide regions; no filled cards, no shadows. Dark scheme: the same calendar at
night (warm charcoal paper, bone ink).

STORY: The owner opens the app, reads ON AIR, the frequency, station, listeners and battery in
one look, sees "All checks fine", glances at which days the family listened, taps a day to see
those listens, and leaves. When something breaks, the broken check leads with its fix.

FIRST VIEWPORT: Top bar with "FM Streamer" and today's date. A full-width leaf: status chip
and sound state, the frequency at ~120sp, station, song, a three-column row (listening now,
listened today, battery), the Start/Stop pill. Then one checks line. Then the month grid,
starting in the first viewport. Problems render above the leaf and dim it.

FORM: Wall Calendar, position 5 of 7 on the grounded list; seed:412d0fb671f48945.
Signature move: listening history drawn as the calendar month, tap a day for its listens.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
