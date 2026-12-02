---
name: FM Streamer
description: A home FM station's console, read like today's leaf on a Malayalam wall calendar.
colors:
  paper: "#FAF8F2"
  paper-deep: "#F1EDE2"
  ink: "#171717"
  ink-soft: "#5C574D"
  rule: "#D9D4C7"
  faded: "#B9B3A6"
  almanac-red: "#B3001B"
  on-red: "#FFFFFF"
  saffron: "#F4B400"
  on-saffron: "#171717"
  day-low: "#FCF0CC"
  day-mid: "#F9DE8A"
  paper-night: "#191816"
  paper-deep-night: "#23211E"
  ink-night: "#EEEAE0"
  ink-soft-night: "#A9A397"
  rule-night: "#37342E"
  faded-night: "#5B574F"
  almanac-red-night: "#FF6B6B"
  on-red-night: "#191816"
  on-saffron-night: "#191816"
  day-low-night: "#3A3117"
  day-mid-night: "#6A5414"
  board: "#111110"
  board-tile: "#232321"
  board-tile-top: "#2B2B28"
  board-split: "#080808"
  board-strip: "#0C0C0B"
  board-rule: "#2A2A27"
  board-ink: "#F5F5F0"
  board-muted: "#A3A29A"
  board-dim: "#8C8B83"
  board-amber: "#F5A300"
  board-on-amber: "#141005"
  board-red: "#FF6B5E"
typography:
  numeral-leaf:
    fontFamily: "Barlow Condensed"
    fontSize: "128sp"
    fontWeight: 600
    lineHeight: "120sp"
    letterSpacing: "-2sp"
  numeral-fact:
    fontFamily: "Barlow Condensed"
    fontSize: "30sp"
    fontWeight: 600
    lineHeight: "34sp"
  numeral-unit:
    fontFamily: "Barlow Condensed"
    fontSize: "28sp"
    fontWeight: 500
  numeral-date:
    fontFamily: "Barlow Condensed"
    fontSize: "20sp"
    fontWeight: 500
  numeral-day:
    fontFamily: "Barlow Condensed"
    fontSize: "16sp"
    fontWeight: 500
  numeral-today:
    fontFamily: "Barlow Condensed"
    fontSize: "20sp"
    fontWeight: 600
  headline:
    fontFamily: "Roboto"
    fontSize: "24sp"
    fontWeight: 400
    lineHeight: "32sp"
  title-large:
    fontFamily: "Roboto"
    fontSize: "22sp"
    fontWeight: 400
    lineHeight: "28sp"
  title:
    fontFamily: "Roboto"
    fontSize: "16sp"
    fontWeight: 500
    lineHeight: "24sp"
    letterSpacing: "0.2sp"
  title-small:
    fontFamily: "Roboto"
    fontSize: "14sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0.1sp"
  body:
    fontFamily: "Roboto"
    fontSize: "16sp"
    fontWeight: 400
    lineHeight: "24sp"
    letterSpacing: "0.5sp"
  body-medium:
    fontFamily: "Roboto"
    fontSize: "14sp"
    fontWeight: 400
    lineHeight: "20sp"
    letterSpacing: "0.2sp"
  body-small:
    fontFamily: "Roboto"
    fontSize: "12sp"
    fontWeight: 400
    lineHeight: "16sp"
    letterSpacing: "0.4sp"
  label:
    fontFamily: "Roboto"
    fontSize: "14sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0.1sp"
  label-small:
    fontFamily: "Roboto"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.5sp"
  status-chip:
    fontFamily: "Roboto"
    fontSize: "14sp"
    fontWeight: 700
    lineHeight: "20sp"
    letterSpacing: "1.2sp"
rounded:
  tag: "4dp"
  pill: "999dp"
  flap: "8px"
spacing:
  hairline: "1dp"
  row-gap: "12dp"
  section-bottom: "16dp"
  leaf-step: "18dp"
  gutter: "20dp"
  touch-min: "48dp"
  day-cell-min: "52dp"
  section-row-min: "56dp"
  top-bar: "64dp"
components:
  status-chip-on-air:
    backgroundColor: "{colors.saffron}"
    textColor: "{colors.on-saffron}"
    typography: "{typography.status-chip}"
    rounded: "{rounded.tag}"
    padding: "5dp 10dp"
  status-chip-problem:
    backgroundColor: "{colors.almanac-red}"
    textColor: "{colors.on-red}"
    typography: "{typography.status-chip}"
    rounded: "{rounded.tag}"
    padding: "5dp 10dp"
  status-chip-idle:
    textColor: "{colors.ink}"
    typography: "{typography.status-chip}"
    rounded: "{rounded.tag}"
    padding: "5dp 10dp"
  button-start:
    backgroundColor: "{colors.ink}"
    textColor: "{colors.paper}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
    height: "{spacing.touch-min}"
  button-stop:
    textColor: "{colors.ink}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
    height: "{spacing.touch-min}"
  button-fix:
    backgroundColor: "{colors.almanac-red}"
    textColor: "{colors.on-red}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
  section-title-row:
    textColor: "{colors.ink}"
    typography: "{typography.title}"
    height: "{spacing.section-row-min}"
    padding: "0 20dp"
  check-row:
    textColor: "{colors.ink}"
    typography: "{typography.body}"
    height: "{spacing.touch-min}"
    padding: "6dp 0"
  day-cell:
    textColor: "{colors.ink}"
    typography: "{typography.numeral-day}"
    height: "{spacing.day-cell-min}"
    padding: "2dp 5dp 3dp 5dp"
  day-cell-full:
    backgroundColor: "{colors.saffron}"
    textColor: "{colors.on-saffron}"
  listening-now-tag:
    backgroundColor: "{colors.saffron}"
    textColor: "{colors.on-saffron}"
    typography: "{typography.label}"
    rounded: "{rounded.tag}"
    padding: "2dp 8dp"
---

# Design System: FM Streamer

Scope: the Android app screen (Jetpack Compose, `app/src/main/kotlin/com/example/fmstreamer/ui`), the wall calendar. The listener web page in `app/src/main/assets/web` has its own look, the departure board, described in [Web page](#web-page-the-departure-board) at the end; its colors are the `board-*` tokens.

## Overview

**Creative North Star: "Today's Leaf"**

The screen reads like the day's sheet on a Malayalam wall calendar. One huge numeral, the tuned frequency, carries the screen the way the date carries a calendar leaf. Around it sit a few plain facts: the station, the song, who is listening, how long the family listened today, and the battery. Below the leaf, the last 30 days of listening are drawn as the month grid, and tapping a day lists its listens. It is a console for a device that mostly runs on its own, so the calm state is quiet and a broken state is loud.

The material is paper and print. A warm off-white ground, near-black numerals, and two inks used sparingly: almanac red for problems and Sundays, saffron for on air and for days with listening. Regions are divided by hairline rules, never by cards, tonal containers or shadows. At night the same calendar holds, on warm charcoal paper with bone-colored ink.

The system deliberately refuses the category default of stacked tonal cards with icon-title-text rows. Density is moderate: a full-bleed column with a 20dp gutter, regions stacked top to bottom, secondary regions folded until asked for.

**Key Characteristics:**
- One giant condensed numeral (the frequency) as the screen's anchor.
- Listening history as a five-week calendar month, shaded by minutes listened.
- Hairline rules between regions; no cards, no elevation, no shadows.
- Red means a problem (or a Sunday); saffron means on air or listened.
- Fixed palette, no wallpaper-derived color; day and night are the same calendar.
- Problems lead the screen with their fix; the leaf steps back by muting its ink.

## Colors

A printed-calendar palette: paper and ink do almost all the work, with two festival inks held back for meaning. Values are fixed in code (`CalendarDay`, `CalendarNight`); Material dynamic color is not used, because the calendar is the app's identity.

### Primary
- **Saffron** (`saffron`, same in both schemes): on air and listening. Fills the ON AIR chip, the "Listening now" tag, and the month-grid days with more than 90 minutes of listening. Mapped to Material `primaryContainer` and `tertiary`.
- **Day Low / Day Mid** (`day-low`, `day-mid`, and their night versions): the two lighter steps of the listening scale. Days with 1 to 30 minutes take Day Low, days with 31 to 90 minutes take Day Mid. Day Mid is also Material `secondaryContainer`.

### Secondary
- **Almanac Red** (`almanac-red` / `almanac-red-night`): problems, and Sundays on the month grid. Covers the problem band tint, the warning icon on a failed check, the fix button fill, the red status chip (No radio, No antenna), the "needs attention" badge, the low-battery fact, and field errors. Mapped to Material `error`; `on-red` is its text color.

### Neutral
- **Calendar Paper** (`paper` / `paper-night`): the ground of the whole screen. Material `background`, `surface` and the lower surface containers all resolve to it.
- **Deep Paper** (`paper-deep` / `paper-deep-night`): a slightly deeper sheet for text fields and the higher surface containers (Material `surfaceVariant`, `surfaceContainer` and above).
- **Numeral Ink** (`ink` / `ink-night`): all primary text and the numerals. Also Material `primary`, so a filled Material button (Start streaming, Save, Add) is an ink pill with paper text.
- **Soft Ink** (`ink-soft` / `ink-soft-night`): secondary text, hints, badges, labels, the "MHz" unit, the date in the top bar, and the frequency numeral when the leaf steps back. 6.8:1 on day paper, 7.1:1 on night paper. Material `secondary`, `onSurfaceVariant` and `outline`.
- **Hairline** (`rule` / `rule-night`): every rule between regions and the month-grid lines. Material `outlineVariant`.
- **Faded** (`faded` / `faded-night`): dates on the month grid that fall outside the 30 days kept. Decorative only; nothing readable depends on it.

### Named Rules
**The Two Inks Rule.** Red and saffron carry meaning, never decoration. Red marks something broken (or a Sunday date); saffron marks on air or listening. Everything else is paper and ink.

**The Fixed Calendar Rule.** The palette never follows the wallpaper. Night is the same calendar at night (charcoal paper, bone ink), not an inverted or tinted scheme. Saffron keeps one value in both.

**The Full Day Rule.** Sunday red only sits on bare paper. On any listened day the date takes ink (`on-saffron` on a full-saffron day over 90 minutes), because red on the day fills drops below 4.5:1, worst at night.

## Typography

**Display Font:** Barlow Condensed, Medium and SemiBold (bundled, OFL), used only as `Numerals`
**Body Font:** Roboto (the Android system sans, via Material 3's default `Typography()`)

**Character:** Barlow Condensed sets figures like a printed calendar date: tall, narrow, confident. Roboto stays out of the way for every word on the screen.

### Hierarchy
- **Leaf numeral** (SemiBold 600, 128sp, line height 120sp, tracking -2sp): the frequency, or "Off" when stopped. Auto-sizes down to 56sp to stay on one line. The only display-size text on the screen.
- **Fact numeral** (SemiBold 600, 30sp / 34sp): the three facts under the leaf (listening now, listened today, battery).
- **Unit** (Medium 500, 28sp): the "MHz" beside the frequency, in Soft Ink, baseline-aligned 14dp above the numeral's foot.
- **Date numerals** (Medium 500, 20sp in the top bar; month-grid days Medium 16sp, today SemiBold 20sp).
- **Headline** (Roboto Regular, 24sp / 32sp): the station name on the leaf.
- **Title Large** (Roboto Regular, 22sp / 28sp): "FM Streamer" in the top bar.
- **Title** (Roboto Medium, 16sp / 24sp): section titles, web addresses.
- **Title Small** (Roboto Medium, 14sp / 20sp): day heading and listen times in the day list.
- **Body** (Roboto Regular, 16sp / 24sp): leaf sentences, the song, check labels, station names (raised to Medium).
- **Body Medium / Small** (14sp / 20sp; 12sp / 16sp): hints; station sub-lines; log lines (monospace).
- **Label** (Roboto Medium, 14sp / 20sp): badges, button text, sound state. **Label Small** (12sp / 16sp): fact captions, weekday initials, minutes in a day cell (raised to SemiBold).
- **Status chip** (Roboto Bold 700, 14sp, tracking 1.2sp, uppercase): the on-air state, inside its chip only.

### Named Rules
**The Numerals Only Rule.** Barlow Condensed sets numbers and dates (frequency, facts, top-bar date, day cells) and nothing else. Words stay in Roboto.

**The One Giant Rule.** Only the frequency is display size. No other element competes with it.

## Layout

Units are Android dp (spacing, size) and sp (type); 1dp equals 1px at the baseline density.

Four pages on a Material bottom navigation bar: Home, Listening, Stations, Setup. Every page shares one frame: a 64dp top bar (the page name left, today's date right, in the status-bar inset), a hairline, the page as its own scrolling column with 24dp of trailing space, a hairline, and the navigation bar on paper (no tonal elevation). The selected item's indicator is saffron with on-saffron icon; unselected items are ink-soft. Home's item carries a red count badge while any check fails, so a problem is visible from every page; Listening's carries a saffron count while someone listens. While the keyboard is open the bottom bar is hidden and the page ends at the keyboard's top edge. System Back from any page returns to Home; each page keeps its own scroll position. Pages change with an instant cut: on the low-end phone this runs on, a cross-fade kept two pages drawing for every frame and stuttered.

Home: problems band (only when a check fails), the leaf, the checks line. Listening: the month grid (titled with its months) and the selected day's listens. Stations: the saved-station editor, always open. Setup: the web page address and port, then recent events. Every region uses the same 20dp side gutter (`Gutter`), so text aligns down each page and rules run full-bleed.

Inside the leaf: 20dp top and bottom padding, 12dp from chip row to numeral, 18dp steps between the numeral block, the facts and the Start/Stop button. The facts are three equal columns with 12dp gaps under their own hairline.

A folding region has a title row at least 56dp tall; its content sits 16dp above the closing rule with 12dp between items. Check rows and buttons keep a 48dp minimum touch height; month-grid cells are at least 52dp tall (taller with large text) and one seventh of the width, and never narrower than 48dp: on a narrow phone the grid widens into the side gutter, keeping at least 8dp of it. In landscape and on wide screens, pages stop at 640dp wide, centred, clear of side nav bars and cutouts. Only the checks line folds (closed by default); the other regions are always open on their own pages.

There are no breakpoints: the screen is a single phone column, and large text is absorbed by the numeral's auto-size and the wrapping rows.

## Elevation & Depth

Flat. No shadows and no tonal elevation anywhere: Material surface containers are all mapped to paper or deep paper so components cannot lift themselves. Depth and grouping come from hairline rules, from the 4dp tag shapes, and from the two inks. The only tinted area is the problems band, a full-bleed wash of almanac red at 8% alpha that reads as a stamp on the sheet, not a raised card.

### Named Rules
**The Hairline Rule.** Regions are separated by a 1dp rule in `rule`, full width, never by a card, a container fill or a shadow.

**The Step Back Rule.** When a problem shows above, the leaf mutes its frequency to Soft Ink. It never uses transparency or a scrim.

## Shapes

Mostly square and printed. The month grid is a square-cornered box with 1dp hairline cell lines; the selected day gets a 2dp ink border. Small status marks (the on-air chip, the "Listening now" tag) use a 4dp corner, like a rubber stamp. Buttons keep the Material 3 default full pill. The on-air dot is an 8dp circle. Icons are the few Material glyph paths in `AppIcons`, 20 to 24dp.

## Components

### Section
The calendar's region: title row, content, hairline under it.
- **Title row:** Title type in ink, at least 56dp tall, 20dp gutter. An optional badge on the right in Label type, Soft Ink, or Almanac Red when `alert` is set.
- **Folding:** with a toggle the whole title row is the button, an expand chevron in Soft Ink follows the badge, and state is announced as Expanded / Collapsed. Content shows and hides with Compose's default `AnimatedVisibility` (expand plus fade).
- **Content:** 20dp sides, 16dp bottom, 12dp between items, then the rule.

### CheckRow
One requirement, quiet when met and loud when not.
- **Met:** a 20dp check glyph in ink, the label in Body.
- **Not met:** a 20dp warning glyph in Almanac Red, the label, the detail below it as a hint, and the fix as a filled red pill button on the right (`on-red` text).
- **Height:** at least 48dp, 6dp vertical padding, 12dp between icon and text.
- **Problems band:** failed checks render in a full-bleed band above the leaf (red at 8% alpha, 8dp vertical padding, rule under it). When all checks pass the band is absent and the checks collapse to one line: "All checks fine", badge "4 of 4".

### StatusLeaf (signature)
Today's leaf: the on-air state in one look.
- **Chip row:** the status chip on the left; on the right, when on air, the sound state ("Sound coming through" / "No sound yet") in Label, Soft Ink.
- **Status chip states:** On air is saffron with an ink dot; No radio and No antenna are almanac red; Stopped and Radio off are an ink outline on paper. Uppercase Bold label, 4dp corners, 5dp by 10dp padding.
- **Numeral:** the frequency in the leaf numeral style with "MHz" beside it, or "Off" when stopped, "—" with no frequency. Ink when on air, Soft Ink otherwise or when a problem shows.
- **Line under it:** the station name in Headline (or a Soft Ink note if the station sends none), the song in Body, Soft Ink; when not on air, one plain sentence saying why.
- **Facts:** a hairline, then three columns: listening now, listened today, battery. A value stays on one line; at large text it shrinks (down to 16sp) to fit its column rather than wrapping. Battery reads "charging" with a bolt glyph, or turns Almanac Red at 20% or below when not charging.
- **Start / Stop:** full-width 48dp pill. Start is filled ink with paper text; Stop is transparent with a 1.5dp ink outline.
- **Motion (the leaf turn):** when the frequency changes, the new numeral slides up from a third of its height and fades in over 320ms; the old one slides up and out over 220ms while fading over 160ms. When the system's animator duration scale is 0 (animations off), the change is an instant cut. The scale is read once when the numeral is first composed.

### MonthGrid (signature)
The listening history as a wall-calendar month.
- **Frame:** weekday initials (S M T W T F S, Label Small; Sunday in red, the rest Soft Ink), then five or six weeks, Sunday first, from the week of the oldest kept day to the Saturday of this week (so all 30 days always show), in a 1dp `rule` box with hairline cell lines.
- **Fill by minutes listened:** none for zero, Day Low up to 30, Day Mid up to 90, Saffron above 90.
- **Date:** top-left in date numerals; the first of a month reads "1 Dec". Ink by default, red on Sundays, `on-saffron` on full days, Faded outside the 30 days kept. Today is SemiBold 20sp.
- **Minutes:** bottom-right, "35m" or "2h", Label Small SemiBold.
- **Selection:** tapping a kept day draws a 2dp ink border and lists that day's listens below (Today, Yesterday, or the full date; total on the right; rows divided by hairlines). Days outside the kept range are not tappable. Each cell announces its date and how long was listened.
- **Listen row:** time and length in Title Small, device and address and station path as hints; a live listen shows the saffron "Listening now" tag in place of its length.

### Inputs and secondary actions
Material 3 outlined text fields (port, add frequency, rename) on the paper palette, with red error states and supporting text. Secondary actions are Material text buttons or outlined pills in ink; icon actions are plain icon buttons with spoken labels.

## Do's and Don'ts

### Do:
- **Do** let the frequency be the only display-size element (128sp Barlow Condensed SemiBold, auto-size down to 56sp).
- **Do** divide regions with a full-width 1dp rule in `rule` and keep every region on the 20dp gutter.
- **Do** use Barlow Condensed for numbers and dates only, and Roboto for every word.
- **Do** keep red for problems and Sunday dates, and saffron for on air and listening days.
- **Do** put a failed check above the leaf with its one-tap fix, and mute the leaf's numeral to Soft Ink while it shows.
- **Do** cut motion to an instant change when the system's animations are off.
- **Do** keep 48dp minimum touch targets and spoken labels on icon-only buttons and day cells.

### Don't:
- **Don't** wrap regions in filled or tonal cards, and don't add elevation or shadows.
- **Don't** use red or saffron as decoration, and don't set red text on a saffron fill.
- **Don't** take colors from the wallpaper (no Material dynamic color).
- **Don't** dim the leaf with transparency or a scrim; mute its ink instead.
- **Don't** add a second display-size numeral or a second typeface for words.

## Web page: the departure board

The listener page (`app/src/main/assets/web`) is a railway departure board, for family members
opening it from an iPhone home screen. Dark only: the board is the world in every light.

- **Flaps (signature).** The playing frequency on split-flap tiles: `board-tile` with a lighter
  top half (`board-tile-top`), a 2px `board-split` line through the middle, `flap` radius,
  Barlow Condensed Bold in `board-ink`. The dot is a narrow tile with no background. On a
  station change only the changed tiles flip, once, staggered 70ms; never while the dial is
  dragged, and not at all with reduced motion.
- **Station name** sits under the flaps in Barlow Condensed SemiBold capitals; the song under it
  in Barlow, `board-muted`.
- **Amber is the board's lamp:** the play button, the station frequencies, the playing row's lamp
  and name, the hint line, the saved-station dots on the dial. `board-red` only for problems and
  a low battery.
- **Rows, not cards.** Stations are full-width rows split by 1px `board-rule` lines: a lamp, the
  name, the frequency right-aligned in amber.
- **Top line:** "Radio" in spaced capitals, then the radio phone's network (icon and "Wi-Fi" or
  "Mobile data") and battery (icon and percent), both `board-muted`.
- **Lock screen and icon** are PNGs drawn on the phone (`web/Artwork.kt`) in the same board: the
  frequency on flaps with the station name in amber; the icon is "FM" on two flaps.
- **Type:** Barlow Condensed for the board's letters and numbers, Barlow for sentences, both
  served from the phone. Plain words only; no units or technical terms.

