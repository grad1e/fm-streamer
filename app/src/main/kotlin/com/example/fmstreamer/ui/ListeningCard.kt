package com.example.fmstreamer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Who listened from which device, when, for how long and to what (the last 30 days). */
@Composable
fun ListeningCard(listens: List<Listen>, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  val now = listens.count { it.end == null }
  val badge = when {
    now > 0 -> "$now now"
    listens.isEmpty() -> null
    else -> "last ${day(listens.first().start).lowercase()}"
  }
  Section("Listening history", modifier, badge = badge, expanded = open, onToggle = { open = !open }) {
    if (listens.isEmpty()) Hint("Nobody has listened yet. Each listen shows here with its device and stations.")
    listens.take(SHOWN).forEachIndexed { i, l ->
      if (i > 0) HorizontalDivider()
      ListenRow(l)
    }
    if (listens.size > SHOWN) Hint("${listens.size - SHOWN} older listens not shown (kept for 30 days).")
  }
}

@Composable
private fun ListenRow(l: Listen, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val headline = if (l.end == null) "Listening now · since ${time(l.start)}"
    else "${day(l.start)} ${time(l.start)} · ${duration(l.end - l.start)}"
    Text(headline, fontWeight = FontWeight.SemiBold)
    Hint("${l.device} · ${l.address}")
    if (l.stations.isNotEmpty()) Hint(l.stations.joinToString(" → "))
  }
}

private const val SHOWN = 30

private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

private fun time(ms: Long): String = local(ms).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private fun day(ms: Long): String {
  val date = local(ms).toLocalDate()
  val today = LocalDate.now()
  return when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM"))
  }
}

private fun duration(ms: Long): String {
  val minutes = (ms / 60_000).toInt()
  return when {
    minutes < 1 -> "under a minute"
    minutes < 60 -> "$minutes min"
    else -> "${minutes / 60} h ${minutes % 60} min"
  }
}
