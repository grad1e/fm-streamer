package com.example.fmstreamer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.service.DayData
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
@OptIn(ExperimentalLayoutApi::class)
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
  // The keyboard: the frame ends at its top edge, so a focused field scrolls into view above it,
  // and the bottom bar steps aside while it's open (it would only take room from the field).
  val keyboard = WindowInsets.isImeVisible
  Column(modifier.fillMaxSize().imePadding()) {
    PageTopBar(page.title, now)
    // Pages switch instantly: a cross-fade keeps two pages composed and drawn for every frame
    // of the fade, which stutters on this phone.
    // In landscape, keep clear of side nav bars and cutouts, and hold the page to a readable
    // width instead of stretching hairlines and rows across the whole screen.
    Box(
      Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
      contentAlignment = Alignment.TopCenter,
    ) {
      pages.SaveableStateProvider(page.name) {
        val scroll = rememberScrollState()
        val viewport = remember(scroll) { PageViewport(scroll) }
        Column(
          Modifier
            .widthIn(max = MAX_PAGE_WIDTH)
            .fillMaxSize()
            .onGloballyPositioned { viewport.bounds = it.boundsInWindow() }
            .verticalScroll(scroll),
        ) {
          CompositionLocalProvider(LocalPageViewport provides viewport) { content(page) }
          Spacer(Modifier.height(24.dp))
        }
      }
    }
    if (!keyboard) {
      Rule()
      PageBar(page, onPage, problems, listeningNow)
    }
  }
}

/** The page's scroll and where it shows on screen, so a dragged row can scroll the page. */
class PageViewport(val scroll: ScrollState) {
  /** The visible part of the page, in window coordinates. */
  var bounds = Rect.Zero
}

val LocalPageViewport = staticCompositionLocalOf<PageViewport?> { null }

/** Pages stop growing past this width (landscape, tablets); they're lists of rows, not dashboards. */
private val MAX_PAGE_WIDTH = 640.dp

@Composable
private fun PageTopBar(title: String, now: Long) {
  val date = remember(now / 60_000) {
    Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM"))
  }
  Row(
    Modifier
      .fillMaxWidth()
      .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)))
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
              p == Page.HOME && problems > 0 -> Badge(
                containerColor = cal.red,
                contentColor = cal.onRed,
                modifier = Modifier.clearAndSetSemantics { contentDescription = if (problems == 1) "1 problem" else "$problems problems" },
              ) { Text("$problems") }
              p == Page.LISTENING && listeningNow > 0 -> Badge(
                containerColor = cal.saffron,
                contentColor = cal.onSaffron,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "$listeningNow listening now" },
              ) { Text("$listeningNow") }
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
  dataUse: com.example.fmstreamer.service.DataUse,
  onStart: () -> Unit,
  onStop: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val problems = remember(checks) { checks.filter { !it.ok } }
  val today = remember(listens, now) { listenedToday(listens, now) }
  Column(modifier) {
    ProblemsBlock(problems)
    StatusLeaf(
      stream,
      problemShown = problems.isNotEmpty(),
      listenedTodayMs = today,
      battery = battery,
      onStart = onStart,
      onStop = onStop,
    )
    ChecksSection(checks)
    DataUseSection(dataUse)
  }
}

@Composable
fun ListeningPage(listens: List<Listen>, now: Long, dataDays: Map<String, DayData>, modifier: Modifier = Modifier) {
  ListeningSection(listens, now, dataDays, modifier)
}

@Composable
fun StationsPage(stations: List<Station>, scan: ScanState, scanBlocked: String?, actions: StationActions, modifier: Modifier = Modifier) {
  StationsCard(stations, scan, scanBlocked, actions, modifier)
}

@Composable
fun SetupPage(
  addresses: List<String>,
  port: Int,
  onPortChange: (Int) -> Unit,
  tailnet: com.example.fmstreamer.web.TailnetStatus,
  tailnetAction: TailnetAction,
  onSignIn: () -> Unit,
  onSignOut: () -> Unit,
  familyKey: String?,
  publicAddress: String,
  familyActions: FamilyLinkActions,
  log: List<String>,
  modifier: Modifier = Modifier,
) {
  Column(modifier) {
    AddressSection(addresses, port, onPortChange)
    TailscaleSection(tailnet, tailnetAction, onSignIn, onSignOut)
    FamilyLinkSection(familyKey, publicAddress, familyActions.newKey, familyActions.setAddress, familyActions.share)
    LogSection(log)
  }
}

/** What the Family link section can do. */
class FamilyLinkActions(
  val newKey: () -> Unit,
  val setAddress: (String) -> Unit,
  val share: (String) -> Unit,
)
