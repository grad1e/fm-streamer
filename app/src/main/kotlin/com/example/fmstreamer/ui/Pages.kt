package com.example.fmstreamer.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.ui.components.AppIcons
import com.example.fmstreamer.ui.components.Gutter
import com.example.fmstreamer.ui.components.Rule
import com.example.fmstreamer.ui.theme.Calendar
import com.example.fmstreamer.ui.theme.Numerals
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The app's pages, in bottom-bar order. Home answers "is it working"; the rest is detail. */
enum class Page(val label: String, val title: String, val icon: ImageVector) {
  HOME("Home", "FM Streamer", AppIcons.Home),
  LISTENING("Listening", "Listening", AppIcons.Calendar),
  STATIONS("Stations", "Stations", AppIcons.Radio),
  SETUP("Setup", "Setup", AppIcons.Tune),
}

/**
 * The frame every page shares: a top bar naming the page (with today's date, like a calendar
 * sheet's head), the page itself, and the bottom navigation bar. System Back from any other page
 * returns Home. A problem shows as a badge on Home, so it's visible from every page.
 */
@Composable
fun AppFrame(
  page: Page,
  onPage: (Page) -> Unit,
  problems: Int,
  listeningNow: Int,
  now: Long,
  modifier: Modifier = Modifier,
  content: @Composable (Page) -> Unit,
) {
  BackHandler(enabled = page != Page.HOME) { onPage(Page.HOME) }
  val pages = rememberSaveableStateHolder() // keeps each page's scroll position
  val context = LocalContext.current
  val animate = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
  Column(modifier.fillMaxSize()) {
    PageTopBar(page.title, now)
    AnimatedContent(
      targetState = page,
      transitionSpec = { if (animate) fadeIn(tween(180)) togetherWith fadeOut(tween(90)) else fadeIn(tween(0)) togetherWith fadeOut(tween(0)) },
      label = "page",
      modifier = Modifier.weight(1f),
    ) { shown ->
      pages.SaveableStateProvider(shown.name) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          content(shown)
          Spacer(Modifier.height(24.dp))
        }
      }
    }
    Rule()
    PageBar(page, onPage, problems, listeningNow)
  }
}

@Composable
private fun PageTopBar(title: String, now: Long) {
  val date = remember(now / 60_000) {
    Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM"))
  }
  Row(
    Modifier
      .fillMaxWidth()
      .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)))
      .height(64.dp)
      .padding(horizontal = Gutter),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
    Text(date, style = TextStyle(fontFamily = Numerals, fontWeight = FontWeight.Medium, fontSize = 20.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  Rule()
}

@Composable
private fun PageBar(page: Page, onPage: (Page) -> Unit, problems: Int, listeningNow: Int) {
  val cal = Calendar.colors
  NavigationBar(containerColor = cal.paper, tonalElevation = 0.dp) {
    Page.entries.forEach { p ->
      NavigationBarItem(
        selected = p == page,
        onClick = { onPage(p) },
        icon = {
          BadgedBox(badge = {
            when {
              p == Page.HOME && problems > 0 -> Badge(containerColor = cal.red, contentColor = cal.onRed) { Text("$problems") }
              p == Page.LISTENING && listeningNow > 0 -> Badge(containerColor = cal.saffron, contentColor = cal.onSaffron) { Text("$listeningNow") }
            }
          }) { Icon(p.icon, contentDescription = null) }
        },
        label = { Text(p.label) },
        colors = NavigationBarItemDefaults.colors(
          selectedIconColor = cal.onSaffron,
          selectedTextColor = cal.ink,
          indicatorColor = cal.saffron,
          unselectedIconColor = cal.inkSoft,
          unselectedTextColor = cal.inkSoft,
        ),
      )
    }
  }
}

/** Home: problems first, then today's leaf and the checks line. */
@Composable
fun HomePage(
  stream: StreamState,
  checks: List<HealthCheck>,
  listens: List<Listen>,
  now: Long,
  battery: PhoneBattery.Reading?,
  onStart: () -> Unit,
  onStop: () -> Unit,
) {
  val problems = checks.filter { !it.ok }
  ProblemsBlock(problems)
  StatusLeaf(
    stream,
    problemShown = problems.isNotEmpty(),
    listenedTodayMs = listenedToday(listens, now),
    battery = battery,
    onStart = onStart,
    onStop = onStop,
  )
  ChecksSection(checks)
}

@Composable
fun ListeningPage(listens: List<Listen>, now: Long) {
  ListeningSection(listens, now)
}

@Composable
fun StationsPage(stations: List<Station>, scan: ScanState, canScan: Boolean, actions: StationActions) {
  StationsCard(stations, scan, canScan, actions)
}

@Composable
fun SetupPage(addresses: List<String>, port: Int, onPortChange: (Int) -> Unit, log: List<String>) {
  AddressSection(addresses, port, onPortChange)
  LogSection(log)
}
