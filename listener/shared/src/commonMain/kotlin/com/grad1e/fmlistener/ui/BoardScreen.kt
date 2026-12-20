package com.grad1e.fmlistener.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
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
 * Picks the layout from the space there is:
 * - not listening: the player alone, centred, like the web page;
 * - half-folded foldable: the station on the upright half, dial, buttons and stations on the flat half;
 * - wide (tablet, unfolded foldable, landscape): player beside the stations;
 * - otherwise one scrolling column.
 */
@Composable
fun BoardScreen(state: BoardState, actions: BoardActions, hinge: Hinge?, modifier: Modifier = Modifier) {
  var origin by remember { mutableStateOf(Offset.Zero) }
  BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.localToWindow(Offset.Zero) }) {
    val density = LocalDensity.current
    val w = maxWidth
    val h = maxHeight
    when {
      !state.listening -> Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Column(Modifier.widthIn(max = 560.dp)) {
          TopBar(state, actions)
          NowShowing(state, flapHeight(w, h * 0.3f))
          Controls(state, actions, Modifier.padding(top = 28.dp))
          Message(state)
        }
      }

      hinge != null -> {
        val top = with(density) { (hinge.top - origin.y).toDp() }.coerceIn(120.dp, h - 120.dp)
        val bottom = with(density) { (hinge.bottom - origin.y).toDp() }.coerceIn(top, h - 120.dp)
        Column(Modifier.fillMaxSize()) {
          Column(Modifier.fillMaxWidth().height(top).padding(horizontal = 20.dp), verticalArrangement = Arrangement.Center) {
            TopBar(state, actions)
            NowShowing(state, flapHeight(w, top * 0.42f))
          }
          Spacer(Modifier.height(bottom - top))
          Column(Modifier.fillMaxWidth().weight(1f)) {
            Dial(state, actions, Modifier.padding(top = 8.dp))
            Controls(state, actions, Modifier.padding(top = 12.dp), compact = true)
            Message(state)
            StationGrid(state, actions, Modifier.weight(1f))
          }
        }
      }

      w >= 700.dp && h >= 420.dp -> Row(Modifier.fillMaxSize()) {
        Column(
          Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
          verticalArrangement = Arrangement.Center,
        ) {
          TopBar(state, actions)
          NowShowing(state, flapHeight(w / 2, h * 0.24f))
          Dial(state, actions, Modifier.padding(top = 18.dp))
          Controls(state, actions, Modifier.padding(top = 22.dp))
          Message(state)
        }
        Box(Modifier.padding(vertical = 24.dp).width(1.dp).fillMaxHeight().background(Board.rule))
        StationGrid(state, actions, Modifier.weight(1f).fillMaxHeight())
      }

      else -> StationGrid(state, actions, Modifier.fillMaxSize()) {
        item(span = { GridItemSpan(maxLineSpan) }) {
          Column {
            TopBar(state, actions)
            NowShowing(state, flapHeight(w, h * 0.16f))
            Dial(state, actions, Modifier.padding(top = 18.dp))
            Controls(state, actions, Modifier.padding(top = 22.dp))
            Message(state)
          }
        }
      }
    }
  }
}

/** Tiles as tall as fit: about 5 tiles across the width, and no more than [tallest]. */
private fun flapHeight(width: Dp, tallest: Dp): Dp = minOf(width / 4.6f, tallest, 128.dp).coerceAtLeast(56.dp)

@Composable
private fun TopBar(state: BoardState, actions: BoardActions) {
  var menu by remember { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("FM STREAMER", style = cond(17, spacing = 0.14f, color = Board.muted))
    Spacer(Modifier.weight(1f))
    state.status?.let { s ->
      s.network?.let { Text(if (it == "wifi") "Wi-Fi" else "Mobile data", style = body(15)) }
      s.battery?.let { b ->
        Text(
          "${b.percent}%" + if (b.charging) " ⚡" else "",
          style = body(15, if (b.percent < 20 && !b.charging) Board.bad else if (b.charging) Board.brand else Board.muted),
          modifier = Modifier.padding(start = 14.dp).semantics { contentDescription = "Radio phone battery ${b.percent} percent" + if (b.charging) ", charging" else "" },
        )
      }
    }
    Box {
      Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { menu = true }.semantics { contentDescription = "More" },
        contentAlignment = Alignment.Center,
      ) { GlyphIcon(Glyph.More, Board.muted, Modifier.size(22.dp)) }
      DropdownMenu(menu, onDismissRequest = { menu = false }) {
        DropdownMenuItem(text = { Text("Change radio or sign out") }, onClick = {
          menu = false
          actions.onChangeRadio()
        })
      }
    }
  }
}

@Composable
private fun NowShowing(state: BoardState, tileHeight: Dp) {
  val s = state.status
  val name = when {
    state.preview != null -> s?.stations?.firstOrNull { it.f == state.preview }?.name ?: ""
    state.changing != null -> "Tuning…"
    else -> s?.station.orEmpty()
  }
  Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Flaps(state.frequency, tileHeight)
    Text(
      name.uppercase(),
      style = cond(34),
      textAlign = TextAlign.Center,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = 14.dp).heightIn(min = 40.dp),
    )
    Text(
      if (state.preview == null && state.changing == null) s?.song.orEmpty() else "",
      style = body(17),
      textAlign = TextAlign.Center,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.heightIn(min = 24.dp),
    )
  }
}

@Composable
private fun Dial(state: BoardState, actions: BoardActions, modifier: Modifier) {
  Box(modifier.fillMaxWidth().background(Board.strip)) {
    Dial(
      value = tenths(state.changing?.takeIf { it.isNotEmpty() } ?: state.status?.frequency),
      saved = state.status?.stations.orEmpty().mapNotNull { tenths(it.f) },
      onMove = { t -> actions.onPreview(t?.let(::mhz)) },
      onSettle = { t -> actions.onTune(mhz(t)) },
      enabled = state.changing == null,
    )
  }
}

@Composable
private fun Controls(state: BoardState, actions: BoardActions, modifier: Modifier = Modifier, compact: Boolean = false) {
  val big = if (compact) 84.dp else 100.dp
  val small = if (compact) 54.dp else 60.dp
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
    RoundButton(Glyph.Previous, "Previous station", small, Board.tile, Board.ink, enabled = state.listening && state.changing == null, onClick = actions.onPrevious)
    val stop = state.listening
    Box(contentAlignment = Alignment.Center) {
      RoundButton(
        if (stop) Glyph.Stop else Glyph.Play,
        if (stop) "Stop" else "Play",
        big,
        Board.brand,
        Board.brandInk,
        enabled = !state.busy,
        shadow = true,
        onClick = if (stop) actions.onStop else actions.onPlay,
      )
      if (state.play == PlayState.Connecting || state.busy) {
        CircularProgressIndicator(Modifier.size(big + 10.dp), color = Board.brand, strokeWidth = 3.dp)
      }
    }
    RoundButton(Glyph.Next, "Next station", small, Board.tile, Board.ink, enabled = state.listening && state.changing == null, onClick = actions.onNext)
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
  shadow: Boolean = false,
) {
  // Fade by colour, not with Modifier.alpha: a faded layer under a coloured shadow drew wrongly.
  val fade = if (enabled) 1f else 0.4f
  Box(
    Modifier
      .size(size)
      .then(if (shadow && enabled) Modifier.shadow(14.dp, CircleShape, ambientColor = Board.brand, spotColor = Board.brand) else Modifier)
      .background(fill.copy(alpha = fade), CircleShape)
      .clip(CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
  ) {
    GlyphIcon(glyph, ink.copy(alpha = fade), Modifier.size(size * 0.44f))
  }
}

/** One plain-words line about what's going on, for listeners who aren't technical. */
@Composable
private fun Message(state: BoardState) {
  val s = state.status
  val text = state.note ?: when {
    !state.reachable -> "Can't reach the radio. Check your internet. Trying again…"
    s == null -> "Connecting to the radio…"
    !s.ok -> "The radio phone needs attention. Ask the person who looks after it."
    !s.antenna -> "The radio phone's earphones are unplugged. They are its antenna."
    state.play == PlayState.Connecting -> "Connecting…"
    !state.listening && !s.radioWanted -> "The radio is off. Tap the big button to turn it on."
    !state.listening -> "Tap the big button to listen."
    else -> null
  }
  val bad = text != null && state.note == null && (!state.reachable || s?.ok == false || s?.antenna == false)
  Text(
    text.orEmpty(),
    style = body(16, if (bad) Board.bad else Board.muted),
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp)
      .semantics { liveRegion = LiveRegionMode.Polite },
  )
}

@Composable
private fun StationGrid(
  state: BoardState,
  actions: BoardActions,
  modifier: Modifier,
  header: LazyGridScope.() -> Unit = {},
) {
  val stations = state.status?.stations.orEmpty()
  LazyVerticalGrid(
    columns = GridCells.Adaptive(150.dp),
    state = rememberLazyGridState(),
    modifier = modifier,
    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    header()
    item(span = { GridItemSpan(maxLineSpan) }) {
      Text("STATIONS", style = cond(15, spacing = 0.14f, color = Board.dim), modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
    }
    items(stations, key = { it.f }) { st -> StationCard(st, state, onClick = { actions.onTune(st.f) }) }
  }
}

@Composable
private fun StationCard(station: Station, state: BoardState, onClick: () -> Unit) {
  val current = state.changing == null && station.f == state.status?.frequency
  val pending = state.changing == station.f
  val dimmed = state.changing != null && !pending
  Column(
    Modifier
      .fillMaxWidth()
      .heightIn(min = 76.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(if (current) Board.brandSoft else Board.tile)
      .then(if (current) Modifier.border(BorderStroke(2.dp, Board.brand), RoundedCornerShape(10.dp)) else Modifier)
      .clickable(enabled = state.changing == null && !current, role = Role.Button, onClick = onClick)
      .alpha(if (dimmed) 0.45f else 1f)
      .semantics { selected = current }
      .padding(horizontal = 14.dp, vertical = 12.dp),
  ) {
    Row(verticalAlignment = Alignment.Bottom) {
      Text(station.f, style = cond(28, FontWeight.SemiBold, 0.02f, if (current) Board.brand else Board.ink))
      Spacer(Modifier.weight(1f))
      when {
        pending -> Text("Tuning…", style = body(13, Board.brand))
        current && state.play == PlayState.Playing -> Text("Playing", style = body(13, Board.brand))
      }
    }
    Text(
      station.name?.takeIf { it != station.f }.orEmpty().uppercase(),
      style = cond(17, FontWeight.Medium, 0.06f, Board.muted),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
