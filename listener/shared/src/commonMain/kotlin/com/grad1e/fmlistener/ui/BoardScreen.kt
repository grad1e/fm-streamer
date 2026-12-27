package com.grad1e.fmlistener.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.grad1e.fmlistener.data.PlayState
import com.grad1e.fmlistener.data.Station
import com.grad1e.fmlistener.data.Status
import com.grad1e.fmlistener.data.Visual

/** A horizontal hinge, in window pixels, while a foldable is half open like a laptop. */
data class Hinge(val top: Float, val bottom: Float)

/** Everything the board shows, read from the model once so the parts stay stateless. */
data class BoardState(
  val status: Status?,
  val reachable: Boolean,
  val play: PlayState,
  val busy: Boolean,
  val changing: String?,
  val note: String?,
  /** The frequency under the needle while the dial is being dragged. */
  val preview: String?,
)

class BoardActions(
  val onPlay: () -> Unit,
  val onStop: () -> Unit,
  val onTune: (String) -> Unit,
  val onPrevious: () -> Unit,
  val onNext: () -> Unit,
  val onPreview: (String?) -> Unit,
  val onChangeRadio: () -> Unit,
)

private val BoardState.listening get() = play != PlayState.Stopped

/** The frequency the flaps show: the dial while dragged, then the one being tuned, then the radio's. */
private val BoardState.frequency get() = preview ?: changing?.takeIf { it.isNotEmpty() } ?: status?.frequency

/**
 * A media app's frame: a fixed top bar, a fixed player at the bottom, and only the station list
 * scrolling between them. The layout never changes between playing and stopped.
 * [sound] adds the live visual under the station's name and the sheet to change it; null leaves both out.
 * - phone: the frequency is the first thing in the list and shrinks into the top bar on scroll;
 * - half-folded foldable: the station on the upright half; dial, buttons and stations on the flat half;
 * - wide (tablet, unfolded foldable, landscape): the player beside the stations.
 */
@Composable
fun BoardScreen(state: BoardState, actions: BoardActions, hinge: Hinge?, sound: SoundUi?, modifier: Modifier = Modifier) {
  var origin by remember { mutableStateOf(Offset.Zero) }
  // Kept here, above the layouts, so a sheet stays open when the phone is rotated or folded.
  var details by rememberSaveable { mutableStateOf(false) }
  var tuneSound by rememberSaveable { mutableStateOf(false) }
  if (details) StationDetails(state, onDismiss = { details = false })
  if (tuneSound && sound != null) SoundSheet(sound, state.play, onDismiss = { tuneSound = false })
  val openSound: (() -> Unit)? = if (sound == null) null else ({ tuneSound = true })
  // Null when there is nothing to show, so the layouts close the gap.
  val visual: (@Composable (Dp, Modifier) -> Unit)? = if (sound == null || sound.visual == Visual.Off) null else { height, m ->
    VisualButton(sound.visual, sound.motion, state.play, height, onClick = { tuneSound = true }, m)
  }
  BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.localToWindow(Offset.Zero) }) {
    val density = LocalDensity.current
    val w = maxWidth
    val h = maxHeight
    when {
      hinge != null -> {
        val top = with(density) { (hinge.top - origin.y).toDp() }.coerceIn(160.dp, h - 160.dp)
        val bottom = with(density) { (hinge.bottom - origin.y).toDp() }.coerceIn(top, h - 160.dp)
        Column(Modifier.fillMaxSize()) {
          Column(Modifier.fillMaxWidth().height(top)) {
            TopBar(state, actions, collapsed = false, onDetails = { details = true }, onSound = openSound)
            Banner(state)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
              // A problem's red strip takes the visual's room on a small upright half.
              val v = visual.takeIf { state.problem == null || top >= 440.dp }
              NowShowing(state, flapHeight(w, top * if (v == null) 0.4f else 0.3f), visual = v, visualHeight = if (top < 380.dp) 56.dp else 84.dp)
            }
          }
          Spacer(Modifier.height(bottom - top))
          Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.fillMaxSize()) {
              Dock(state, actions, compact = true)
              Rule()
              StationList(state, actions, Modifier.weight(1f))
            }
            Note(state, Modifier.align(Alignment.BottomCenter))
          }
        }
      }

      w >= 600.dp && w > h -> Row(Modifier.fillMaxSize()) {
        // The player half needs this much height to fit the visual and the song under it (more with
        // a problem's red strip). On lower screens the visual is above the stations instead.
        val roomy = h >= if (state.problem == null) 580.dp else 660.dp
        Column(Modifier.weight(1f).fillMaxHeight()) {
          TopBar(state, actions, collapsed = false, onDetails = { details = true }, onSound = openSound)
          Banner(state)
          Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            NowShowing(state, flapHeight(w / 2, h * 0.2f), beside = h < 520.dp, visual = visual.takeIf { roomy }, visualHeight = if (h >= 700.dp) 112.dp else 84.dp)
          }
          Box {
            Dock(state, actions, compact = h < 520.dp)
            Note(state, Modifier.align(Alignment.TopCenter).offset(y = (-64).dp))
          }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Board.rule))
        StationList(state, actions, Modifier.weight(1f).fillMaxHeight(), title = true) {
          if (visual != null && !roomy) item(key = "visual") { visual(56.dp, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) }
        }
      }

      else -> {
        val list = rememberLazyListState()
        // The big frequency is the list's first item; once it has scrolled away, the top bar shows it small.
        val collapsed by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 120 } }
        Column(Modifier.fillMaxSize()) {
          TopBar(state, actions, collapsed, onDetails = { details = true }, onSound = openSound)
          Banner(state)
          Box(Modifier.fillMaxWidth().weight(1f)) {
            StationList(state, actions, Modifier.fillMaxSize(), listState = list) {
              item(key = "now") {
                val short = h < 700.dp
                NowShowing(
                  state, flapHeight(w, h * 0.15f), Modifier.padding(top = 8.dp, bottom = if (short && visual != null) 12.dp else 20.dp),
                  visual = visual, visualHeight = if (short) 56.dp else 84.dp,
                )
              }
            }
            Note(state, Modifier.align(Alignment.BottomCenter))
          }
          Dock(state, actions, compact = h < 700.dp)
        }
      }
    }
  }
}

/** Tiles as tall as fit: about 5 tiles across the width, and no more than [tallest]. */
private fun flapHeight(width: Dp, tallest: Dp): Dp = minOf(width / 4.6f, tallest, 128.dp).coerceAtLeast(52.dp)

@Composable
private fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Board.rule))

/** Fixed bar: the name (or, once scrolled, the station small), the radio phone's network and battery, and More. */
@Composable
private fun TopBar(state: BoardState, actions: BoardActions, collapsed: Boolean, onDetails: () -> Unit, onSound: (() -> Unit)?) {
  var menu by remember { mutableStateOf(false) }
  Row(
    Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Crossfade(collapsed, Modifier.weight(1f), label = "title") { small ->
      if (small && state.frequency != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(state.frequency.orEmpty(), style = cond(24, color = Board.brand))
          Text(
            state.status?.station.orEmpty().uppercase(),
            style = cond(20, FontWeight.Medium, 0.06f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
          )
        }
      } else {
        Text("FM STREAMER", style = cond(18, spacing = 0.14f, color = Board.muted), modifier = Modifier.semantics { heading() })
      }
    }
    state.status?.let { s ->
      s.network?.let { n ->
        val wifi = n == "wifi"
        GlyphIcon(
          if (wifi) Glyph.Wifi else Glyph.Mobile, Board.muted,
          Modifier.padding(start = 12.dp).size(18.dp).semantics { contentDescription = if (wifi) "Radio on Wi-Fi" else "Radio on mobile data" },
        )
      }
      s.battery?.let { b ->
        val tint = when {
          b.percent < 20 && !b.charging -> Board.bad
          b.charging -> Board.brand
          else -> Board.muted
        }
        Row(
          Modifier.padding(start = 14.dp).semantics(mergeDescendants = true) {
            contentDescription = "Radio phone battery ${b.percent} percent" + if (b.charging) ", charging" else ""
          },
          verticalAlignment = Alignment.CenterVertically,
        ) {
          BatteryIcon(b.percent, b.charging, tint, Modifier.size(width = 24.dp, height = 12.dp))
          Text("${b.percent}%", style = body(14, tint), modifier = Modifier.padding(start = 6.dp))
        }
      }
    }
    Box {
      Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { menu = true }.semantics { contentDescription = "More" },
        contentAlignment = Alignment.Center,
      ) { GlyphIcon(Glyph.More, Board.muted, Modifier.size(22.dp)) }
      DropdownMenu(menu, onDismissRequest = { menu = false }) {
        if (onSound != null) {
          DropdownMenuItem(text = { Text("Sound and visuals") }, onClick = {
            menu = false
            onSound()
          })
        }
        DropdownMenuItem(text = { Text("Station details") }, onClick = {
          menu = false
          onDetails()
        })
        DropdownMenuItem(text = { Text("Change radio or sign out") }, onClick = {
          menu = false
          actions.onChangeRadio()
        })
      }
    }
  }
}

/** What's wrong with the radio or the connection, in words; null when all is well. */
internal val BoardState.problem: String?
  get() = when {
    !reachable -> "Can't reach the radio. Check your internet. Trying again…"
    status == null -> null
    !status.ok -> "The radio phone needs attention. Ask the person who looks after it."
    !status.antenna -> "The radio phone's earphones are unplugged. They are its antenna."
    else -> null
  }

/** A [problem], as a red strip under the top bar until it's fixed. */
@Composable
private fun Banner(state: BoardState) {
  val text = state.problem
  AnimatedVisibility(text != null, enter = expandVertically(), exit = shrinkVertically()) {
    Text(
      text.orEmpty(),
      style = body(15, Board.ink),
      modifier = Modifier.fillMaxWidth().background(Board.badSoft).padding(horizontal = 20.dp, vertical = 12.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
    )
  }
}

/** Short news ("Turning the radio off…"), shown above the player like a snackbar. */
@Composable
private fun Note(state: BoardState, modifier: Modifier) {
  var last by remember { mutableStateOf("") }
  state.note?.let { last = it }
  AnimatedVisibility(state.note != null, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
    Text(
      last,
      style = body(15, Board.ink),
      modifier = Modifier
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .widthIn(max = 520.dp)
        .shadow(6.dp, RoundedCornerShape(10.dp))
        .background(Board.tileTop, RoundedCornerShape(10.dp))
        .padding(horizontal = 16.dp, vertical = 14.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
    )
  }
}

/** The station: frequency, name, the live [visual], and the song. [beside]: name and song next to the frequency, for a low screen. */
@Composable
private fun NowShowing(
  state: BoardState,
  tileHeight: Dp,
  modifier: Modifier = Modifier,
  beside: Boolean = false,
  visual: (@Composable (Dp, Modifier) -> Unit)? = null,
  visualHeight: Dp = 84.dp,
) {
  val s = state.status
  val name = when {
    state.preview != null -> s?.stations?.firstOrNull { it.f == state.preview }?.name?.takeIf { it != state.preview } ?: ""
    state.changing != null -> "Tuning…"
    else -> s?.station.orEmpty()
  }
  val line = when {
    state.preview != null || state.changing != null -> ""
    s == null -> "Connecting to the radio…"
    !state.listening && !s.radioWanted -> "The radio is off"
    else -> s.song.orEmpty()
  }
  if (beside) {
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
      Flaps(state.frequency, tileHeight)
      Column(Modifier.weight(1f, fill = false)) {
        StationName(name, TextAlign.Start)
        SongLine(line, TextAlign.Start)
      }
    }
    return
  }
  Column(modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Flaps(state.frequency, tileHeight)
    StationName(name, TextAlign.Center, Modifier.padding(top = 12.dp))
    if (visual != null) {
      val short = visualHeight < 84.dp
      visual(visualHeight, Modifier.padding(top = if (short) 8.dp else 12.dp, bottom = if (short) 8.dp else 10.dp).widthIn(max = 440.dp))
    }
    SongLine(line, TextAlign.Center)
  }
}

@Composable
private fun StationName(name: String, align: TextAlign, modifier: Modifier = Modifier) = Text(
  name.uppercase(),
  style = cond(32),
  textAlign = align,
  maxLines = 1,
  overflow = TextOverflow.Ellipsis,
  modifier = modifier.heightIn(min = 38.dp),
)

@Composable
private fun SongLine(line: String, align: TextAlign) = Text(
  line,
  style = body(16),
  textAlign = align,
  maxLines = 2,
  overflow = TextOverflow.Ellipsis,
  modifier = Modifier.heightIn(min = 22.dp),
)

/** The fixed player: the tuning strip, then previous, play/stop and next. */
@Composable
private fun Dock(state: BoardState, actions: BoardActions, compact: Boolean) {
  Column(Modifier.fillMaxWidth().background(Board.strip)) {
    Rule()
    Dial(
      value = tenths(state.changing?.takeIf { it.isNotEmpty() } ?: state.status?.frequency),
      saved = state.status?.stations.orEmpty().mapNotNull { tenths(it.f) },
      onMove = { t -> actions.onPreview(t?.let(::mhz)) },
      onSettle = { t -> actions.onTune(mhz(t)) },
      enabled = state.changing == null,
    )
    Controls(state, actions, compact, Modifier.background(Board.board).padding(vertical = if (compact) 10.dp else 16.dp))
  }
}

@Composable
private fun Controls(state: BoardState, actions: BoardActions, compact: Boolean, modifier: Modifier = Modifier) {
  val big = if (compact) 72.dp else 84.dp
  val small = if (compact) 52.dp else 56.dp
  val skip = state.status != null && state.changing == null
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
    RoundButton(Glyph.Previous, "Previous station", small, Board.tile, Board.ink, enabled = skip, onClick = actions.onPrevious)
    val stop = state.listening
    // Always sized for the spinner ring, so the ring appearing never makes the row taller
    // (that pushed the dial up and down).
    Box(Modifier.size(big + 12.dp), contentAlignment = Alignment.Center) {
      RoundButton(
        if (stop) Glyph.Stop else Glyph.Play,
        if (stop) "Stop" else "Play",
        big,
        Board.brand,
        Board.brandInk,
        enabled = !state.busy,
        lifted = true,
        onClick = if (stop) actions.onStop else actions.onPlay,
      )
      if (state.play == PlayState.Connecting || state.busy) {
        CircularProgressIndicator(Modifier.size(big + 10.dp), color = Board.brand, strokeWidth = 3.dp)
      }
    }
    RoundButton(Glyph.Next, "Next station", small, Board.tile, Board.ink, enabled = skip, onClick = actions.onNext)
  }
}

@Composable
private fun RoundButton(
  glyph: Glyph,
  label: String,
  size: Dp,
  fill: Color,
  ink: Color,
  enabled: Boolean,
  onClick: () -> Unit,
  lifted: Boolean = false,
) {
  // Fade by colour, not with Modifier.alpha: a faded layer under a shadow drew wrongly.
  val fade = if (enabled) 1f else 0.4f
  Box(
    Modifier
      .size(size)
      .then(if (lifted && enabled) Modifier.shadow(6.dp, CircleShape) else Modifier)
      .background(fill.copy(alpha = fade), CircleShape)
      .clip(CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    GlyphIcon(glyph, ink.copy(alpha = fade), Modifier.size(size * 0.44f))
  }
}

/** The stations as departure-board rows. [header] puts items above them (the phone's big frequency). */
@Composable
private fun StationList(
  state: BoardState,
  actions: BoardActions,
  modifier: Modifier,
  title: Boolean = false,
  listState: LazyListState = rememberLazyListState(),
  header: LazyListScope.() -> Unit = {},
) {
  val stations = state.status?.stations.orEmpty()
  LazyColumn(modifier, state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
    header()
    item(key = "title") {
      Text(
        "STATIONS",
        style = cond(15, spacing = 0.14f, color = Board.dim),
        modifier = Modifier.padding(start = 20.dp, top = if (title) 18.dp else 4.dp, bottom = 6.dp).semantics { heading() },
      )
    }
    items(stations, key = { it.f }) { st ->
      Rule()
      StationRow(st, state, onClick = { actions.onTune(st.f) })
    }
    if (stations.isNotEmpty()) item(key = "end") { Rule() }
  }
}

@Composable
private fun StationRow(station: Station, state: BoardState, onClick: () -> Unit) {
  val current = state.changing == null && station.f == state.status?.frequency
  val pending = state.changing == station.f
  val dimmed = state.changing != null && !pending
  val ink = if (dimmed) 0.45f else 1f
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = 60.dp)
      .background(if (current) Board.brandSoft else Color.Transparent)
      .clickable(enabled = state.changing == null && !current, role = Role.Button, onClick = onClick)
      .semantics(mergeDescendants = true) { selected = current }
      .padding(horizontal = 20.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      station.f,
      style = cond(26, FontWeight.SemiBold, 0.02f, (if (current || pending) Board.brand else Board.ink).copy(alpha = ink)),
      modifier = Modifier.width(76.dp),
    )
    Text(
      station.name?.takeIf { it != station.f }.orEmpty().uppercase(),
      style = cond(20, FontWeight.Medium, 0.06f, (if (current) Board.ink else Board.muted).copy(alpha = ink)),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    when {
      pending -> Text("TUNING…", style = cond(15, spacing = 0.1f, color = Board.brand))
      current && state.play == PlayState.Playing -> Lamp("PLAYING")
      current && state.status?.radioOn == true -> Lamp("ON AIR", lit = false)
    }
  }
}

/** A small board lamp with a label: amber when lit. */
@Composable
private fun Lamp(label: String, lit: Boolean = true) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).background(if (lit) Board.brand else Board.dim, CircleShape))
    Text(label, style = cond(15, spacing = 0.1f, color = if (lit) Board.brand else Board.dim), modifier = Modifier.padding(start = 6.dp))
  }
}
