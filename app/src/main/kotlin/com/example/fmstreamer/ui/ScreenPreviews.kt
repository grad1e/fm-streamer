package com.example.fmstreamer.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.FoundStation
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
  add(Listen(previewNow - 20 * 60_000, null, "iPhone · Safari", "203.0.113.7", listOf("Radio Mango (91.9)"), user = "Asha"))
  add(Listen(previewNow - 9 * 3_600_000, previewNow - 8 * 3_600_000, "Android · Chrome", "192.168.1.105", listOf("RED (93.5)", "Club FM (94.3)")))
  listOf(1 to 45, 2 to 0, 3 to 70, 5 to 130, 6 to 20, 8 to 95, 10 to 40, 12 to 160, 15 to 25, 17 to 60, 20 to 110, 23 to 35, 26 to 80, 28 to 15)
    .filter { it.second > 0 }
    .forEach { (ago, minutes) ->
      val start = previewNow - ago * day - 3_600_000
      add(Listen(start, start + minutes * 60_000L, "Android · Chrome", "192.168.1.105", listOf("Radio Mango (91.9)")))
    }
}

private val previewDataDays: Map<String, com.example.fmstreamer.service.DayData> =
  java.time.Instant.ofEpochMilli(previewNow).atZone(java.time.ZoneId.systemDefault()).toLocalDate().let { today ->
    mapOf(
      today.toString() to com.example.fmstreamer.service.DayData(8_400_000, 62_200_000),
      today.minusDays(1).toString() to com.example.fmstreamer.service.DayData(41_000_000, 3_000_000),
    )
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

private val noUserActions = UserActions({ _, _ -> }, { _, _, _ -> }, {}, {}, {}, {})

private val previewPeople = listOf(
  com.example.fmstreamer.data.Person("a", "Asha", previewNow - 20 * 86_400_000L, listOf("iPhone · Safari"), previewNow - 3 * 3_600_000L),
  com.example.fmstreamer.data.Person("b", "Ravi", previewNow - 20 * 86_400_000L, listOf("iPhone · Safari", "Mac · Safari"), previewNow - 26 * 3_600_000L),
  com.example.fmstreamer.data.Person("c", "Meera", previewNow - 86_400_000L, emptyList(), null),
)

@Composable
private fun PreviewScreen(
  state: StreamState,
  shizuku: ShizukuStatus,
  device: DeviceChecks,
  battery: PhoneBattery.Reading?,
  page: Page = Page.HOME,
  usersAction: UsersAction = UsersAction(),
  scan: ScanState = ScanState.Idle,
) {
  FMStreamerTheme {
    val checks = healthChecks(shizuku, device, noActions)
    // The preview renderer starts in keyboard mode and focuses the first focusable item, which
    // draws a grey focus fill the phone never shows. Keep focus out so the images match the app.
    Surface(
      color = MaterialTheme.colorScheme.background,
      modifier = Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup(),
    ) {
      AppFrame(page, onPage = {}, problems = checks.count { !it.ok }, listeningNow = state.listeners, now = previewNow) { shown ->
        when (shown) {
          Page.HOME -> HomePage(
            state, checks, previewListens, previewNow, battery,
            com.example.fmstreamer.service.DataUse(sendingKbps = 66, mobileTodayBytes = 41_900_000, wifiTodayBytes = 312_000_000, onMobile = true),
            onStart = {}, onStop = {},
          )
          Page.LISTENING -> ListeningPage(previewListens, previewNow, previewDataDays)
          Page.STATIONS -> StationsPage(previewStations, scan, scanBlocked = null, actions = noStationActions)
          Page.USERS -> UsersPage(previewPeople, "radio.example.com", usersAction, previewNow, setOf("Asha"), noUserActions)
          Page.SETUP -> SetupPage(
            listOf("192.168.1.20"), 8000, onPortChange = {},
            tailnet = com.example.fmstreamer.web.TailnetStatus(state = "Running", dnsName = "fm-radio.example.ts.net", ip = "100.64.0.7", account = "owner@example.com"),
            tailnetAction = TailnetAction(), onSignIn = {}, onSignOut = {},
            log = listOf("2026-11-28T17:22:58 Shizuku engine connected", "2026-11-28T17:23:10 a listener connected"),
          )
        }
      }
    }
  }
}

private val onAir = StreamState(
  running = true, engineConnected = true, antenna = true, live = true, listeners = 2,
  radio = RadioStatus(on = true, frequency = "91.9", ps = "MANGO", rt = "Pavizha Mazha · Athiran"),
  stations = previewStations,
)
private val allGood = DeviceChecks(earphones = true, battery = true, notifications = true)

@Preview(name = "Home", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HomePreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(66, charging = true))

@Preview(name = "Home, dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun HomeDarkPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(66, charging = true))

@Preview(name = "Home, problem", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ProblemPreview() = PreviewScreen(
  StreamState(running = true, engineConnected = false, antenna = false, stations = previewStations, radio = RadioStatus(frequency = "91.9")),
  ShizukuStatus.NOT_RUNNING,
  allGood.copy(earphones = false),
  PhoneBattery.Reading(14, charging = false),
)

@Preview(name = "Home, stopped, large text", widthDp = 390, heightDp = 844, fontScale = 1.3f, showBackground = true)
@Composable
private fun StoppedLargePreview() = PreviewScreen(StreamState(stations = previewStations), ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(80, charging = false))

@Preview(name = "Home, on air, large text", widthDp = 390, heightDp = 844, fontScale = 1.5f, showBackground = true)
@Composable
private fun OnAirLargePreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, PhoneBattery.Reading(100, charging = true))

@Preview(name = "Listening, narrow phone", widthDp = 360, heightDp = 800, showBackground = true)
@Composable
private fun ListeningNarrowPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, null, Page.LISTENING)

@Preview(name = "Listening", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ListeningPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, null, Page.LISTENING)

@Preview(name = "Stations", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun StationsPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, null, Page.STATIONS)

@Preview(name = "Stations after a scan", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun ScannedPreview() = PreviewScreen(
  onAir, ShizukuStatus.ACTIVE, allGood, null, Page.STATIONS,
  scan = ScanState.Done(listOf(FoundStation("104.0", "MIRCHI", -63), FoundStation("91.9", "MANGO", -68), FoundStation("98.3", "", -84), FoundStation("102.3", "", -93))),
)

@Preview(name = "Users", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun UsersPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, null, Page.USERS)

@Preview(name = "Users, details to send", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun UsersSendPreview() = PreviewScreen(
  onAir, ShizukuStatus.ACTIVE, allGood, null, Page.USERS,
  UsersAction(toSend = Credentials("Meera", "mango-river-lamp-42")),
)

@Preview(name = "Setup, dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SetupDarkPreview() = PreviewScreen(onAir, ShizukuStatus.ACTIVE, allGood, null, Page.SETUP)
