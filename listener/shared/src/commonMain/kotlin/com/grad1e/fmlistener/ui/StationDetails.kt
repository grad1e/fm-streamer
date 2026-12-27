package com.grad1e.fmlistener.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.grad1e.fmlistener.data.Status

/** A sheet with the playing station's technical details; it follows [state] while open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationDetails(state: BoardState, onDismiss: () -> Unit) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = Board.tile,
    contentColor = Board.ink,
  ) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
      Text("STATION DETAILS", style = cond(18, spacing = 0.14f), modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
      // The board's red strip is dimmed behind this sheet, so a problem is said here too.
      state.problem?.let { Text(it, style = body(15, Board.bad), modifier = Modifier.padding(bottom = 12.dp)) }
      detailRows(state.status).forEach { (label, value, signal) ->
        Box(Modifier.fillMaxWidth().height(1.dp).background(Board.dim.copy(alpha = 0.3f)))
        Row(
          Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(label, style = body(16))
          Text(value, style = body(16, Board.ink), textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 16.dp))
          signal?.let { SignalBars(signalSteps(it), Modifier.padding(start = 12.dp)) }
        }
      }
      val hint = when {
        state.problem != null -> null // Play can't help
        state.status == null -> "Connecting to the radio…"
        !state.status.radioOn -> "Press Play to see the sound and stream details."
        else -> null
      }
      hint?.let { Text(it, style = body(15), modifier = Modifier.padding(top = 12.dp)) }
    }
  }
}

private class DetailRow(val label: String, val value: String, val signalDbm: Int? = null) {
  operator fun component1() = label
  operator fun component2() = value
  operator fun component3() = signalDbm
}

/** 1 (hardly there) to 5. Empty frequencies measure about -91 to -99 dBm, good stations -60 to -70. */
private fun signalSteps(dbm: Int): Int = when {
  dbm >= -70 -> 5
  dbm >= -76 -> 4
  dbm >= -82 -> 3
  dbm >= -88 -> 2
  else -> 1
}

private fun signalWords(dbm: Int): String = when (signalSteps(dbm)) {
  5, 4 -> "Strong"
  3, 2 -> "Fair"
  else -> "Very weak"
}

/** Five rising bars, lit up to [steps]. The row's text says the same. */
@Composable
private fun SignalBars(steps: Int, modifier: Modifier = Modifier) {
  Canvas(modifier.size(28.dp, 20.dp)) {
    val gap = 2.dp.toPx()
    val wide = (size.width - gap * 4) / 5
    for (i in 0 until 5) {
      val tall = size.height * (i + 2) / 6
      val color = if (i >= steps) Board.dim.copy(alpha = 0.35f) else if (steps == 1) Board.bad else Board.brand
      drawRect(color, Offset(i * (wide + gap), size.height - tall), Size(wide, tall))
    }
  }
}

private fun detailRows(s: Status?): List<DetailRow> = buildList {
  fun add(row: Pair<String, String>) = add(DetailRow(row.first, row.second))
  s?.frequency?.let { add("Frequency" to "$it MHz") }
  s?.station?.let { add("Name" to it) }
  val d = s?.details
  if (d != null) add("Name it broadcasts" to (d.broadcastName ?: "None"))
  s?.song?.let { add("Text it broadcasts" to it) }
  d?.signalDbm?.let { add(DetailRow("Radio signal", "${signalWords(it)}, $it dBm".replace('-', '−'), it)) }
  if (d != null) add("Sound level" to (d.levelDb?.let { "$it dB".replace('-', '−') } ?: "–"))
  if (d?.codec != null && d.kbps != null) add("Stream" to "${d.codec}, ${d.kbps} kbps")
  d?.sampleRate?.let { hz ->
    val khz = "${hz / 1000}.${hz % 1000 / 100} kHz"
    add("Sample rate" to if (d.channels == null) khz else "$khz, ${d.channels} channel" + if (d.channels == 1) "" else "s")
  }
  s?.network?.let { add("Radio phone's internet" to if (it == "wifi") "Wi-Fi" else "Mobile data") }
}
