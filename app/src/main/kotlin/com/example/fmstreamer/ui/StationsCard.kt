package com.example.fmstreamer.ui

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.data.Stations
import com.example.fmstreamer.ui.components.AppIcons
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section
import com.example.fmstreamer.ui.theme.Numerals

/** Edits to the station list, sent to the caller. */
interface StationActions {
  fun add(f: String)
  fun remove(f: String)
  fun move(f: String, delta: Int)
  fun rename(f: String, label: String)
  fun scan()
}

/**
 * The stations on the web page, in two regions: the saved list (drag to reorder, tap to rename
 * or remove) and adding more (scan, or type a frequency). Typing in progress (a rename, a
 * frequency) is saveable, so it survives switching pages and rotating.
 */
@Composable
fun StationsCard(
  stations: List<Station>,
  scan: ScanState,
  scanBlocked: String?,
  actions: StationActions,
  modifier: Modifier = Modifier,
) {
  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  Column(modifier) {
    Section("Saved stations", badge = "${stations.size}") {
      if (stations.isEmpty()) {
        Hint("No stations yet. Scan or type one in below.")
      } else {
        Hint("Listeners see them in this order. Drag a handle to move a station; tap a station to rename or remove it.")
        StationList(stations, editing, onEdit = { editing = it }, actions)
      }
    }
    Section("Add a station") {
      ScanBlock(scan, scanBlocked, stations, onScan = actions::scan, onAdd = actions::add)
      AddFrequencyRow(stations, onAdd = actions::add)
    }
  }
}

/** Width of the frequency column, so names line up in every list on the page. */
private val FrequencyColumn = 76.dp

/** A frequency in the calendar's numerals, shrinking to fit its column at large font sizes. */
@Composable
private fun Frequency(f: String, modifier: Modifier = Modifier) {
  BasicText(
    f,
    style = TextStyle(fontFamily = Numerals, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 32.sp, color = MaterialTheme.colorScheme.onSurface),
    maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 28.sp),
    modifier = modifier.width(FrequencyColumn).padding(end = 12.dp),
  )
}

/**
 * One drag of a saved station: which one, how far it has moved, and the place it would drop
 * into. Row heights and tops are measured per station, so rows of different heights (a
 * "Broadcasts X" line, a name that wraps at a large font size) still drop where they look.
 */
private class Reorder {
  var key by mutableStateOf<String?>(null)
  var offset by mutableFloatStateOf(0f)
  var target by mutableIntStateOf(-1)
  /** Which way the finger last moved (-1 up, +1 down, 0 not yet): auto-scroll only follows it. */
  var heading = 0
  /** The frequencies in the order just dropped, shown until the saved list catches up. */
  var dropped by mutableStateOf<List<String>?>(null)
  val heights = mutableStateMapOf<String, Int>()
  /** Each row's top in the window, before the drag moves it. */
  val tops = HashMap<String, Float>()
  /** The shown order and the tick, for the gesture code; set after each composition is applied. */
  var order: List<Station> = emptyList()
  var onTick: () -> Unit = {}

  val from get() = indexIn(order)
  private fun indexIn(list: List<Station>) = list.indexOfFirst { it.f == key }
  val draggedHeight get() = key?.let { heights[it] } ?: 0

  fun start(f: String) { key = f; offset = 0f; heading = 0; target = from }

  /** The finger moved by [dy]: remember its direction, then move the row. */
  fun fingerBy(dy: Float) {
    if (dy != 0f) heading = if (dy < 0) -1 else 1
    moveBy(dy)
  }

  /** Moves the dragged row by [dy], within the list, and ticks when its drop place changes. */
  fun moveBy(dy: Float) {
    val i = from.takeIf { it >= 0 } ?: return
    val up = (0 until i).sumOf { heights[order[it].f] ?: 0 }.toFloat()
    val down = (i + 1..order.lastIndex).sumOf { heights[order[it].f] ?: 0 }.toFloat()
    offset = (offset + dy).coerceIn(-up, down)
    val t = placeFor(i)
    if (t != target) { target = t; onTick() }
  }

  /** The place the row lands: past each neighbour once it has covered half of that neighbour. */
  private fun placeFor(i: Int): Int {
    var t = i
    var covered = 0f
    val steps = if (offset > 0) (i + 1..order.lastIndex) else (i - 1 downTo 0)
    for (j in steps) {
      val h = heights[order[j].f] ?: break
      if (kotlin.math.abs(offset) > covered + h / 2f) { t = j; covered += h } else break
    }
    return t
  }

  /** How far row [i] of the shown [list] steps aside to make room. */
  fun shift(list: List<Station>, i: Int): Int {
    val a = indexIn(list)
    if (a < 0 || i == a) return 0
    return when (i) {
      in (a + 1)..target -> -draggedHeight
      in target until a -> draggedHeight
      else -> 0
    }
  }

  /** Ends the drag; returns the station and how many places it moved (0: none). */
  fun finish(): Pair<String, Int>? {
    val f = key ?: return null
    val a = from
    val b = target
    cancel()
    if (a < 0 || b < 0 || a == b) return null
    dropped = order.map { it.f }.toMutableList().apply { add(b, removeAt(a)) }
    return f to (b - a)
  }

  fun cancel() { key = null; offset = 0f; target = -1; heading = 0 }

  /**
   * [stations] in the dropped order while the save catches up. Dropped only applies while it
   * holds exactly the saved stations, so a save that never lands (the list changed under it)
   * can't leave a stale order on screen.
   */
  fun shown(stations: List<Station>): List<Station> {
    val d = dropped ?: return stations
    if (d.size != stations.size || d.toSet() != stations.map { it.f }.toSet()) return stations
    val byF = stations.associateBy { it.f }
    return d.map { byF.getValue(it) }
  }
}

/**
 * The saved stations. A row's handle drags it to a new place: the other rows step aside while
 * it moves, the page scrolls when it's dragged near the top or bottom, and the new order is
 * saved when it's let go. Handles are locked while a station is open for editing. Screen readers
 * get Move up / Move down actions on the handle instead.
 */
@Composable
private fun StationList(stations: List<Station>, editing: String?, onEdit: (String?) -> Unit, actions: StationActions) {
  val drag = remember { Reorder() }
  val haptics = LocalHapticFeedback.current
  LaunchedEffect(stations) { drag.dropped = null }
  val order = drag.shown(stations)
  SideEffect {
    drag.order = order
    drag.onTick = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
  }
  AutoScroll(drag)

  Column(Modifier.fillMaxWidth()) {
    order.forEachIndexed { i, s ->
      key(s.f) {
        val isDragged = s.f == drag.key
        // Rows glide aside while dragging, and snap into their new places on the drop.
        val shown by animateIntAsState(drag.shift(order, i), if (drag.key == null) snap() else spring(), label = "make room")
        val measured = Modifier
          .onSizeChanged { drag.heights[s.f] = it.height }
          .onGloballyPositioned { drag.tops[s.f] = it.positionInWindow().y }
        if (editing == s.f) {
          EditRow(
            s,
            onSave = { actions.rename(s.f, it); onEdit(null) },
            onCancel = { onEdit(null) },
            onRemove = { actions.remove(s.f); onEdit(null) },
            modifier = measured,
          )
        } else {
          val canDrag = editing == null
          StationRow(
            s,
            onEdit = { onEdit(s.f) },
            canDrag = canDrag,
            handle = Modifier
              .semantics {
                contentDescription = "Move ${s.name ?: s.f}"
                customActions = listOfNotNull(
                  if (i > 0) CustomAccessibilityAction("Move up") { actions.move(s.f, -1); true } else null,
                  if (i < order.lastIndex) CustomAccessibilityAction("Move down") { actions.move(s.f, +1); true } else null,
                )
              }
              .pointerInput(s.f, canDrag) {
                if (!canDrag) return@pointerInput
                try {
                  detectVerticalDragGestures(
                    onDragStart = {
                      drag.start(s.f)
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { drag.finish()?.let { (f, delta) -> actions.move(f, delta) } },
                    onDragCancel = { drag.cancel() },
                    onVerticalDrag = { change, dy -> change.consume(); drag.fingerBy(dy) },
                  )
                } finally {
                  // The gesture stopped without an end or cancel (the row left, the list changed).
                  if (drag.key == s.f) drag.cancel()
                }
              },
            modifier = measured
              .zIndex(if (isDragged) 1f else 0f)
              .graphicsLayer { translationY = if (isDragged) drag.offset else shown.toFloat() }
              .background(if (isDragged) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent),
          )
        }
      }
    }
  }
}

/**
 * Scrolls the page while the dragged row is held near its top or bottom edge, but only toward
 * the edge the finger last moved to: grabbing a row that already sits near an edge doesn't
 * start the page moving.
 */
@Composable
private fun AutoScroll(drag: Reorder) {
  val page = LocalPageViewport.current ?: return
  val density = LocalDensity.current
  val key = drag.key
  LaunchedEffect(key) {
    if (key == null) return@LaunchedEffect
    val edge = with(density) { 72.dp.toPx() }
    val fastest = with(density) { 14.dp.toPx() } // per frame
    while (true) {
      withFrameNanos {}
      val h = drag.heights[key] ?: continue
      val top = (drag.tops[key] ?: continue) + drag.offset
      val view = page.bounds
      val speed = when {
        drag.heading < 0 && top < view.top + edge -> -fastest * ((view.top + edge - top) / edge).coerceAtMost(1f)
        drag.heading > 0 && top + h > view.bottom - edge -> fastest * ((top + h - view.bottom + edge) / edge).coerceAtMost(1f)
        else -> 0f
      }
      if (speed == 0f) continue
      val before = drag.offset
      drag.moveBy(speed) // the row moves on with the finger…
      val room = drag.offset - before
      if (room == 0f) continue
      val used = page.scroll.scrollBy(room) // …and the page scrolls under it by as much
      if (used != room) drag.moveBy(used - room) // the page hit its end: the row stops with it
    }
  }
}

@Composable
private fun StationRow(s: Station, onEdit: () -> Unit, canDrag: Boolean, handle: Modifier, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(
      Modifier.weight(1f).heightIn(min = 64.dp).clickable(onClickLabel = "Rename or remove", onClick = onEdit),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Frequency(s.f)
      Column(Modifier.weight(1f)) {
        Text(
          s.name ?: "No name yet",
          style = MaterialTheme.typography.bodyLarge,
          color = if (s.name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        if (s.label != null && s.rds != null && !s.label.equals(s.rds, ignoreCase = true)) {
          Text("Broadcasts ${s.rds}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
    Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
      // Locked while a station is open for editing: closing it mid-drag would shift the rows.
      Icon(
        AppIcons.DragHandle, contentDescription = null,
        tint = if (canDrag) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outlineVariant,
      )
    }
  }
}

/**
 * A station opened for editing, in its own place in the list: its name, a "Use the name it
 * broadcasts" box when the station sends one, then Remove / Cancel / Save. Ticking the box shows
 * the broadcast name in the locked field and saves no custom name; it opens ticked when the
 * station has no custom name, so the box always shows which name is in use.
 */
@Composable
private fun EditRow(s: Station, onSave: (String) -> Unit, onCancel: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier) {
  var useBroadcast by rememberSaveable(s.f) { mutableStateOf(s.label == null && s.rds != null) }
  var text by rememberSaveable(s.f) { mutableStateOf(s.label ?: s.rds.orEmpty()) }
  val save = { onSave(if (useBroadcast) "" else text) }
  val focus = remember { FocusRequester() }
  val focusManager = LocalFocusManager.current
  // Unticked: type a name. Ticked: the field locks, so let go of it and put the keyboard away.
  LaunchedEffect(useBroadcast) { if (useBroadcast) focusManager.clearFocus() else focus.requestFocus() }
  Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Frequency(s.f)
      OutlinedTextField(
        value = if (useBroadcast) s.rds.orEmpty() else text,
        onValueChange = { text = it.take(30) },
        enabled = !useBroadcast,
        singleLine = true,
        label = { Text("Name") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.weight(1f).focusRequester(focus),
      )
    }
    if (s.rds != null) {
      Row(
        Modifier
          .fillMaxWidth()
          .padding(start = FrequencyColumn - 12.dp)
          .heightIn(min = 48.dp)
          .toggleable(value = useBroadcast, role = Role.Checkbox, onValueChange = { useBroadcast = it }),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Checkbox(checked = useBroadcast, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
        Text("Use the name it broadcasts", style = MaterialTheme.typography.bodyMedium)
      }
    }
    Row(Modifier.fillMaxWidth().padding(start = FrequencyColumn - 12.dp), verticalAlignment = Alignment.CenterVertically) {
      TextButton(onClick = onRemove) { Text("Remove") }
      Spacer(Modifier.weight(1f))
      TextButton(onClick = onCancel) { Text("Cancel") }
      Button(onClick = save, modifier = Modifier.padding(start = 8.dp)) { Text("Save") }
    }
  }
}

@Composable
private fun ScanBlock(scan: ScanState, blocked: String?, saved: List<Station>, onScan: () -> Unit, onAdd: (String) -> Unit) {
  val scanning = scan == ScanState.Scanning
  Row(verticalAlignment = Alignment.CenterVertically) {
    Button(onClick = onScan, enabled = blocked == null && !scanning) {
      Text(if (scanning) "Scanning…" else "Scan for stations")
    }
    if (blocked != null) Hint(blocked, Modifier.padding(start = 12.dp))
  }
  if (scan is ScanState.Done) ScanResults(scan, saved, onAdd)
}

@Composable
private fun ScanResults(scan: ScanState.Done, saved: List<Station>, onAdd: (String) -> Unit) {
  if (scan.found.isEmpty()) { Hint("No stations found."); return }
  val fresh = scan.found.filter { found -> saved.none { it.f == found.f } }
  Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        if (fresh.isEmpty()) "Found ${scan.found.size}, all already saved" else "Found ${scan.found.size}, ${fresh.size} new",
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.weight(1f),
      )
      if (fresh.size > 1) TextButton(onClick = { fresh.forEach { onAdd(it.f) } }) { Text("Add all") }
    }
    scan.found.forEach { found ->
      val station = saved.firstOrNull { it.f == found.f }
      val name = station?.name ?: found.ps.ifBlank { null }
      Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Frequency(found.f)
        Column(Modifier.weight(1f)) {
          Text(
            name ?: "No name",
            style = MaterialTheme.typography.bodyLarge,
            color = if (name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
          )
          found.signalDbm?.let { Hint(signalWords(it)) }
        }
        if (station == null) TextButton(onClick = { onAdd(found.f) }) { Text("Add") } else Hint("Saved", Modifier.padding(horizontal = 12.dp))
      }
    }
    if (scan.found.any { (it.signalDbm ?: 0) < FAIR_DBM }) Hint("A station can be weak because it is off air. Some switch off late at night.")
  }
}

/** Reception in plain words; the listener app uses the same steps. */
private fun signalWords(dbm: Int): String = when {
  dbm >= STRONG_DBM -> "Strong signal"
  dbm >= FAIR_DBM -> "Fair signal"
  else -> "Very weak now"
}

private const val STRONG_DBM = -76
private const val FAIR_DBM = -88

@Composable
private fun AddFrequencyRow(saved: List<Station>, onAdd: (String) -> Unit) {
  var text by rememberSaveable { mutableStateOf("") }
  val f = Stations.normalize(text)
  val already = f != null && saved.any { it.f == f }
  val ok = f != null && !already
  val add = { if (ok) { onAdd(f!!); text = "" } }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
    OutlinedTextField(
      value = text,
      onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' }.take(5) },
      label = { Text("Or type a frequency (MHz)") },
      placeholder = { Text("91.9") },
      singleLine = true,
      isError = text.isNotEmpty() && f == null,
      supportingText = when {
        text.isNotEmpty() && f == null -> { { Text("Use 87.5 to 108.0") } }
        already -> { { Text("Already saved") } }
        else -> null
      },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { add() }),
      modifier = Modifier.weight(1f),
    )
    OutlinedButton(onClick = add, enabled = ok, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) { Text("Add") }
  }
}
