package com.example.fmstreamer.ui

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.layout.onSizeChanged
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
import kotlin.math.roundToInt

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
  canScan: Boolean,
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
      ScanBlock(scan, canScan, stations, onScan = actions::scan, onAdd = actions::add)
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
 * The saved stations. A row's handle drags it to a new place: the other rows step aside while
 * it moves, and the new order is saved when it's let go. Screen readers get Move up / Move down
 * actions on the handle instead.
 */
@Composable
private fun StationList(stations: List<Station>, editing: String?, onEdit: (String?) -> Unit, actions: StationActions) {
  // Shown order: the saved one, or the dropped one until the saved list catches up.
  var order by remember(stations) { mutableStateOf(stations) }
  var dragged by remember { mutableStateOf<String?>(null) }
  var offset by remember { mutableFloatStateOf(0f) }
  var pitch by remember { mutableIntStateOf(0) }
  val haptics = LocalHapticFeedback.current

  val from = order.indexOfFirst { it.f == dragged }
  val target = if (from < 0 || pitch == 0) from else (from + (offset / pitch).roundToInt()).coerceIn(0, order.lastIndex)
  LaunchedEffect(target) { if (target >= 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }

  fun drop() {
    val f = dragged ?: return
    val a = order.indexOfFirst { it.f == f }
    val b = if (a < 0 || pitch == 0) a else (a + (offset / pitch).roundToInt()).coerceIn(0, order.lastIndex)
    if (a >= 0 && b != a) {
      order = order.toMutableList().apply { add(b, removeAt(a)) }
      actions.move(f, b - a)
    }
    dragged = null
    offset = 0f
  }

  Column(Modifier.fillMaxWidth()) {
    order.forEachIndexed { i, s ->
      key(s.f) {
        val isDragged = s.f == dragged
        val shift = when {
          from < 0 || isDragged -> 0
          i in (from + 1)..target -> -pitch
          i in target until from -> pitch
          else -> 0
        }
        // Rows glide aside while dragging, and snap into their new places on the drop.
        val shown by animateIntAsState(shift, if (dragged == null) snap() else spring(), label = "make room")
        if (editing == s.f) {
          EditRow(
            s,
            onSave = { actions.rename(s.f, it); onEdit(null) },
            onCancel = { onEdit(null) },
            onRemove = { actions.remove(s.f); onEdit(null) },
          )
        } else {
          StationRow(
            s,
            onEdit = { onEdit(s.f) },
            handle = Modifier
              .semantics {
                contentDescription = "Move ${s.name ?: s.f}"
                customActions = listOfNotNull(
                  if (i > 0) CustomAccessibilityAction("Move up") { actions.move(s.f, -1); true } else null,
                  if (i < order.lastIndex) CustomAccessibilityAction("Move down") { actions.move(s.f, +1); true } else null,
                )
              }
              .pointerInput(s.f, order) {
                detectVerticalDragGestures(
                  onDragStart = {
                    onEdit(null)
                    dragged = s.f
                    offset = 0f
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  },
                  onDragEnd = { drop() },
                  onDragCancel = { dragged = null; offset = 0f },
                  onVerticalDrag = { change, dy ->
                    change.consume()
                    val at = order.indexOfFirst { it.f == s.f }
                    offset = (offset + dy).coerceIn(-at * pitch.toFloat(), (order.lastIndex - at) * pitch.toFloat())
                  },
                )
              },
            modifier = Modifier
              .zIndex(if (isDragged) 1f else 0f)
              .graphicsLayer { translationY = if (isDragged) offset else shown.toFloat() }
              .background(if (isDragged) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
              .onSizeChanged { pitch = it.height },
          )
        }
      }
    }
  }
}

@Composable
private fun StationRow(s: Station, onEdit: () -> Unit, handle: Modifier, modifier: Modifier = Modifier) {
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
      Icon(AppIcons.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun EditRow(s: Station, onSave: (String) -> Unit, onCancel: () -> Unit, onRemove: () -> Unit) {
  var useBroadcast by rememberSaveable(s.f) { mutableStateOf(s.label == null && s.rds != null) }
  var text by rememberSaveable(s.f) { mutableStateOf(s.label ?: s.rds.orEmpty()) }
  val save = { onSave(if (useBroadcast) "" else text) }
  val focus = remember { FocusRequester() }
  LaunchedEffect(useBroadcast) { if (!useBroadcast) focus.requestFocus() }
  Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
private fun ScanBlock(scan: ScanState, canScan: Boolean, saved: List<Station>, onScan: () -> Unit, onAdd: (String) -> Unit) {
  val scanning = scan == ScanState.Scanning
  Row(verticalAlignment = Alignment.CenterVertically) {
    Button(onClick = onScan, enabled = canScan && !scanning) {
      Text(if (scanning) "Scanning…" else "Scan for stations")
    }
    if (!canScan) Hint("Turn the radio on to scan", Modifier.padding(start = 12.dp))
  }
  if (scan is ScanState.Done) ScanResults(scan, saved, onAdd)
}

@Composable
private fun ScanResults(scan: ScanState.Done, saved: List<Station>, onAdd: (String) -> Unit) {
  val fresh = scan.found.filter { found -> saved.none { it.f == found.f } }
  when {
    scan.found.isEmpty() -> Hint("No stations found.")
    fresh.isEmpty() -> Hint("Found ${scan.found.size}, all already saved.")
    else -> Column(Modifier.fillMaxWidth()) {
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Found ${fresh.size} new", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (fresh.size > 1) TextButton(onClick = { fresh.forEach { onAdd(it.f) } }) { Text("Add all") }
      }
      fresh.forEach { found ->
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
          Frequency(found.f)
          Text(
            found.ps.ifBlank { "No name" },
            style = MaterialTheme.typography.bodyLarge,
            color = if (found.ps.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = { onAdd(found.f) }) { Text("Add") }
        }
      }
    }
  }
}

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
