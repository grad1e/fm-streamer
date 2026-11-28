package com.example.fmstreamer.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The wall-calendar palette: paper, numeral black, almanac red (problems and Sundays only) and
 * saffron (on air, days with listening). Dark is the same calendar at night.
 */
@Immutable
data class CalendarColors(
  val paper: Color,
  /** A slightly deeper paper for inputs and pressed rows. */
  val paperDeep: Color,
  val ink: Color,
  /** Secondary text; ≥4.5:1 on [paper]. */
  val inkSoft: Color,
  /** Hairline rules and grid lines. */
  val rule: Color,
  /** Days outside the 30 days we keep, and other inactive marks. */
  val faded: Color,
  val red: Color,
  val onRed: Color,
  val saffron: Color,
  val onSaffron: Color,
  /** Listening-day fills, light to full. */
  val dayLow: Color,
  val dayMid: Color,
)

val CalendarDay = CalendarColors(
  paper = Color(0xFFFAF8F2),
  paperDeep = Color(0xFFF1EDE2),
  ink = Color(0xFF171717),
  inkSoft = Color(0xFF5C574D),
  rule = Color(0xFFD9D4C7),
  faded = Color(0xFFB9B3A6),
  red = Color(0xFFB3001B),
  onRed = Color(0xFFFFFFFF),
  saffron = Color(0xFFF4B400),
  onSaffron = Color(0xFF171717),
  dayLow = Color(0xFFFCF0CC),
  dayMid = Color(0xFFF9DE8A),
)

val CalendarNight = CalendarColors(
  paper = Color(0xFF191816),
  paperDeep = Color(0xFF23211E),
  ink = Color(0xFFEEEAE0),
  inkSoft = Color(0xFFA9A397),
  rule = Color(0xFF37342E),
  faded = Color(0xFF5B574F),
  red = Color(0xFFFF6B6B),
  onRed = Color(0xFF191816),
  saffron = Color(0xFFF4B400),
  onSaffron = Color(0xFF191816),
  dayLow = Color(0xFF3A3117),
  dayMid = Color(0xFF6A5414),
)
