package com.example.fmstreamer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.ui.components.Pill

fun listenersText(n: Int) = when (n) {
  0 -> "nobody listening"
  1 -> "1 listening"
  else -> "$n listening"
}

/** What's on air, who's listening, and the main Start/Stop button. */
@Composable
fun StatusCard(state: StreamState, onStart: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
  val (headline, ok) = when {
    !state.running -> "Stopped" to false
    !state.engineConnected -> "Waiting for Shizuku" to false
    !state.antenna -> "Earphones unplugged" to false
    state.radio.on -> "On air" to true
    else -> "Radio off" to false
  }
  val colors = MaterialTheme.colorScheme
  Card(
    colors = if (ok) CardDefaults.cardColors(containerColor = colors.primary, contentColor = colors.onPrimary)
    else CardDefaults.cardColors(containerColor = colors.surfaceVariant, contentColor = colors.onSurfaceVariant),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
      when {
        !state.running -> Text("The radio and the web page are off.")
        !state.engineConnected -> Text("Start Shizuku (below) so the radio can run.")
        !state.antenna -> Text("Plug the wired earphones back in: they're the FM antenna.", color = colors.error)
        state.radio.on -> {
          Text(
            listOfNotNull(state.stationName, state.radio.frequency?.let { "$it FM" }).joinToString(" · ").ifEmpty { "…" },
            style = MaterialTheme.typography.titleMedium,
          )
          state.song?.let { Text(it, color = LocalContentColor.current.copy(alpha = 0.85f)) }
        }
        else -> Text("Turns on when someone presses Play on the web page.")
      }
      if (state.running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill(listenersText(state.listeners)) }
      if (state.running) {
        Button(
          onClick = onStop,
          colors = ButtonDefaults.buttonColors(containerColor = colors.error),
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        ) { Text("Stop streaming") }
      } else {
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("Start streaming") }
      }
    }
  }
}
