package com.example.fmstreamer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.service.DayData
import com.example.fmstreamer.ui.components.Gutter
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Rule
import com.example.fmstreamer.ui.components.Section
import com.example.fmstreamer.ui.theme.Calendar
import com.example.fmstreamer.ui.theme.Numerals
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

private const val KEPT_DAYS = 30L

private fun localDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private fun Listen.lengthMs(now: Long) = (end ?: now) - start

/** Milliseconds listened per day (a listen counts on the day it started). */
private fun perDay(listens: List<Listen>, now: Long): Map<LocalDate, Long> =
  listens.groupBy { localDate(it.start) }.mapValues { (_, day) -> day.sumOf { it.lengthMs(now) } }

/** Listened so far today, live listens included. */
fun listenedToday(listens: List<Listen>, now: Long): Long = perDay(listens, now)[localDate(now)] ?: 0L

/**
 * The listening history drawn as a wall-calendar month: five weeks, Sunday first, each day
 * shaded by how long the family listened. Tap a day to see, below, how long they listened, the
 * data the phone used that day ([dataDays], keyed yyyy-MM-dd), and the day's listens.
 */
@Composable
fun ListeningSection(listens: List<Listen>, now: Long, dataDays: Map<String, DayData>, modifier: Modifier = Modifier) {
  val today = localDate(now)
  var selected by rememberSaveable(today) { mutableStateOf(today.toEpochDay()) }
  val days = remember(listens, now) { perDay(listens, now) }
  val months = listOf(gridStart(today), today).map { MONTH_SHORT.format(it) }.distinct().joinToString(" – ")
  Section(months, modifier, badge = "last 30 days") {
    MonthGrid(today, days, LocalDate.ofEpochDay(selected), onSelect = { selected = it.toEpochDay() })
    val day = LocalDate.ofEpochDay(selected)
    DayListens(day, today, listens, now, dataDays[day.toString()])
  }
}

private val DAY_LONG = DateTimeFormatter.ofPattern("EEEE d MMMM")
private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM")

/** A day cell's two lines of text: the 16sp date and the labelMedium (16sp line) duration. */
private val CELL_TEXT_HEIGHT = 40.sp

/** The grid runs from the Sunday of the oldest kept day's week (5 or 6 weeks, so all 30 days show). */
private fun gridStart(today: LocalDate): LocalDate =
  today.minusDays(KEPT_DAYS - 1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))

/** Seven cells of at least 48dp, the smallest comfortable touch target. */
private val GRID_MIN_WIDTH = 48.dp * 7

/**
 * On a narrow phone, widens the grid into the side margins (keeping at least 8dp of them) so each
 * day stays a 48dp touch target. Wider screens are untouched.
 */
private fun Modifier.bleedToTouchWidth() = layout { measurable, constraints ->
  val extra = (GRID_MIN_WIDTH.roundToPx() - constraints.maxWidth).coerceIn(0, 2 * (Gutter - 8.dp).roundToPx())
  val width = constraints.maxWidth + extra
  val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
  layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

@Composable
private fun MonthGrid(today: LocalDate, days: Map<LocalDate, Long>, selected: LocalDate, onSelect: (LocalDate) -> Unit) {
  val cal = Calendar.colors
  val first = gridStart(today)
  val last = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
  val weeks = (ChronoUnit.DAYS.between(first, last).toInt() + 1) / 7
  val oldest = today.minusDays(KEPT_DAYS - 1)
  Column(Modifier.bleedToTouchWidth()) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
      listOf("S", "M", "T", "W", "T", "F", "S").forEachIndexed { i, d ->
        Text(
          d,
          style = MaterialTheme.typography.labelMedium,
          color = if (i == 0) cal.red else cal.inkSoft,
          modifier = Modifier.weight(1f).padding(start = 5.dp),
        )
      }
    }
    // One fixed height for every cell, worked out from the text sizes (so it grows with the
    // phone's font size). Measuring each row's intrinsic height instead lays out all 70 texts
    // twice, which made this page slow to open.
    val cellHeight = with(LocalDensity.current) { (CELL_TEXT_HEIGHT.toDp() + 5.dp).coerceAtLeast(52.dp) }
    Column(Modifier.border(1.dp, cal.rule)) {
      for (week in 0 until weeks) {
        Row {
          for (d in 0 until 7) {
            val date = first.plusDays((week * 7 + d).toLong())
            DayCell(
              date = date,
              ms = days[date] ?: 0L,
              kept = !date.isBefore(oldest) && !date.isAfter(today),
              isToday = date == today,
              isSelected = date == selected,
              lastColumn = d == 6,
              lastRow = week == weeks - 1,
              onClick = { onSelect(date) },
              modifier = Modifier.weight(1f).height(cellHeight),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DayCell(
  date: LocalDate,
  ms: Long,
  kept: Boolean,
  isToday: Boolean,
  isSelected: Boolean,
  lastColumn: Boolean,
  lastRow: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val cal = Calendar.colors
  val minutes = ms / 60_000
  val fill = when {
    !kept || minutes == 0L -> Color.Transparent
    minutes <= 30 -> cal.dayLow
    minutes <= 90 -> cal.dayMid
    else -> cal.saffron
  }
  val sunday = date.dayOfWeek == DayOfWeek.SUNDAY
  val dateColor = when {
    !kept -> cal.faded
    minutes > 90 -> cal.onSaffron
    sunday && minutes == 0L -> cal.red // red only on bare paper: on any fill it drops below 4.5:1 at night
    else -> cal.ink
  }
  val label = DAY_LONG.format(date) +
    if (kept) ", " + (if (minutes == 0L) "nobody listened" else "${durationShort(ms)} listened") else ""
  Box(
    modifier
      .background(fill)
      .drawBehind {
        val w = 1.dp.toPx()
        if (!lastColumn) drawLine(cal.rule, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, size.height), w)
        if (!lastRow) drawLine(cal.rule, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
      }
      .then(if (isSelected) Modifier.border(2.dp, cal.ink) else Modifier)
      .then(if (kept) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
      // one TalkBack stop per day, read as the label (the texts inside would repeat it)
      .clearAndSetSemantics { contentDescription = label; if (kept) selected = isSelected },
  ) {
   Column(Modifier.fillMaxSize().padding(start = 5.dp, end = 5.dp, top = 2.dp, bottom = 3.dp), verticalArrangement = Arrangement.SpaceBetween) {
    Text(
      if (date.dayOfMonth == 1) "1 ${MONTH_SHORT.format(date)}" else "${date.dayOfMonth}",
      style = TextStyle(
        fontFamily = Numerals,
        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = 16.sp,
      ),
      color = dateColor,
      maxLines = 1,
    )
    Text(
      if (kept && minutes > 0) (if (minutes < 60) "${minutes}m" else "${minutes / 60}h") else "",
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = if (minutes > 90) cal.onSaffron else cal.ink,
      modifier = Modifier.align(Alignment.End),
    )
   }
  }
}

/**
 * The selected day: its totals in the Home page's three-fact style (listened, mobile data, Wi-Fi;
 * a dash where no data use was recorded), then its listens, newest first.
 */
@Composable
private fun DayListens(day: LocalDate, today: LocalDate, listens: List<Listen>, now: Long, data: DayData?) {
  val ofDay = remember(listens, day) { listens.filter { localDate(it.start) == day } }
  val heading = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> DAY_LONG.format(day)
  }
  Column(Modifier.padding(top = 8.dp)) {
    Text(heading, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Fact(if (ofDay.isEmpty()) "–" else durationShort(ofDay.sumOf { it.lengthMs(now) }), "listened", Modifier.weight(1f))
      Fact(data?.let { bytesShort(it.mobileBytes) } ?: "–", "mobile data", Modifier.weight(1f))
      Fact(data?.let { bytesShort(it.wifiBytes) } ?: "–", "Wi-Fi", Modifier.weight(1f))
    }
    Rule()
    if (ofDay.isEmpty()) Hint("Nobody listened.", Modifier.padding(top = 10.dp))
    ofDay.forEachIndexed { i, l ->
      if (i > 0) Rule()
      ListenRow(l, now)
    }
  }
}

@Composable
private fun ListenRow(l: Listen, now: Long) {
  val time = Instant.ofEpochMilli(l.start).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
  Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(time, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      if (l.end == null) {
        Text(
          "Listening now",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = Calendar.colors.onSaffron,
          modifier = Modifier.background(Calendar.colors.saffron, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        )
      } else {
        Text(durationShort(l.lengthMs(now)), style = MaterialTheme.typography.titleSmall)
      }
    }
    Hint(listOfNotNull(l.user, l.device, l.address).joinToString(" · "))
    if (l.stations.isNotEmpty()) Hint(l.stations.joinToString(" → "))
  }
}

