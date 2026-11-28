package com.example.fmstreamer.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.RadioStatus
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.ui.theme.FMStreamerTheme

// Sample data for previews only (synthetic, not from a real phone).

private val previewNow = 1_795_866_000_000L // a Friday evening

private val previewStations = listOf(
  Station("91.9", "Radio Mango", "MANGO"),
  Station("93.5", null, "RED"),
  Station("94.3", "Club FM", "CLUB"),
)

private val previewListens: List<Listen> = buildList {
  val day = 86_400_000L
  add(Listen(previewNow - 20 * 60_000, null, "iPhone · Safari", "192.168.1.1", listOf("Radio Mango (91.9)")))
  add(Listen(previewNow - 9 * 3_600_000, previewNow - 8 * 3_600_000, "Android · Chrome", "192.168.1.105", listOf("RED (93.5)", "Club FM (94.3)")))
  listOf(1 to 45, 2 to 0, 3 to 70, 5 to 130, 6 to 20, 8 to 95, 10 to 40, 12 to 160, 15 to 25, 17 to 60, 20 to 110, 23 to 35, 26 to 80, 28 to 15)
    .filter { it.second > 0 }
    .forEach { (ago, minutes) ->
      val start = previewNow - ago * day - 3_600_000
      add(Listen(start, start + minutes * 60_000L, "Android · Chrome", "192.168.1.105", listOf("Radio Mango (91.9)")))
    }
}

private val noActions = object : HealthActions {
  override fun openShizuku() = Unit
  override fun allowShizuku() = Unit
  override fun retryShizuku() = Unit
  override fun installShizuku() = Unit
  override fun fixBattery() = Unit
  override fun fixNotifications() = Unit
}

private val noStationActions = object : StationActions {
  override fun add(f: String) = Unit
  override fun remove(f: String) = Unit
  override fun move(f: String, delta: Int) = Unit
  override fun rename(f: String, label: String) = Unit
  override fun scan() = Unit
}

@Composable
private fun PreviewScreen(state: StreamState, shizuku: ShizukuStatus, device: DeviceChecks, battery: PhoneBattery.Reading?) {
  FMStreamerTheme {
    val checks = healthChecks(shizuku, device, noActions)
    val problems = checks.filter { !it.ok }
    Surface(color = MaterialTheme.colorScheme.background) { Column {
      PreviewTopBar(previewNow)
      ProblemsBlock(problems)
      Column(Modifier.then(if (problems.isEmpty()) Modifier else Modifier.alphaDim())) {
        StatusLeaf(state, listenedToday(previewListens, previewNow), battery, onStart = {}, onStop = {})
        ChecksSection(checks)
        ListeningSection(previewListens, previewNow)
        StationsCard(previewStations, ScanState.Idle, canScan = true, actions = noStationActions)
        AddressSection(listOf("192.168.1.20"), 8000, onPortChange = {})
        LogSection(listOf("2026-11-28T17:23:10 a listener connected", "2026-11-28T17:22:58 Shizuku engine connected"))
      }
    } }
  }
}

private val onAir = StreamState(
  running = true, engineConnected = true, antenna = true, live = true, listeners = 2,
  radio = RadioStatus(on = true, frequency = "91.9", ps = "MANGO", rt = "Pavizha Mazha · Athiran"),
  stations = previewStations,
)
private val allGood = DeviceChecks(earphones = true, battery = true, notifications = true)

@Preview(name = "On air", widthDp = 390, heightDp = 1500, showBackground = true)
@Composable
private fun OnAirPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(66, charging = true))

@Preview(name = "On air, dark", widthDp = 390, heightDp = 1500, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun OnAirDarkPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(66, charging = true))

@Preview(name = "Problem", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun ProblemPreview() = PreviewScreen(
  StreamState(running = true, engineConnected = false, antenna = false, stations = previewStations, radio = RadioStatus(frequency = "91.9")),
  ShizukuStatus.NOT_RUNNING,
  allGood.copy(earphones = false),
  PhoneBattery.Reading(14, charging = false),
)

@Preview(name = "Stopped, large text", widthDp = 390, heightDp = 900, fontScale = 1.3f, showBackground = true)
@Composable
private fun StoppedLargePreview() = PreviewScreen(StreamState(stations = previewStations), ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(80, charging = false))
