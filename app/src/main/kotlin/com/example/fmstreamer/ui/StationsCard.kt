package com.example.fmstreamer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.data.Stations
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section
import com.example.fmstreamer.ui.components.AppIcons
import com.example.fmstreamer.ui.components.IconAction

/** Edits to the station list, sent to the caller. */
interface StationActions {
  fun add(f: String)
  fun remove(f: String)
  fun move(f: String, delta: Int)
  fun rename(f: String, label: String)
  fun scan()
}

/**
 * The stations on the web page: scan, add, rename, reorder, remove. Typing in progress (a rename,
 * a frequency) is saveable, so it survives switching pages and rotating.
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
  Section("Saved stations", modifier, badge = "${stations.size}") {
    if (stations.isEmpty()) Hint("No stations yet")
    stations.forEachIndexed { i, s ->
      if (editing == s.f) {
        RenameRow(s, onSave = { actions.rename(s.f, it); editing = null })
      } else {
        StationRow(
          s,
          canMoveUp = i > 0,
          canMoveDown = i < stations.lastIndex,
          onEdit = { editing = s.f },
          onMove = { actions.move(s.f, it) },
          onRemove = { actions.remove(s.f) },
        )
      }
    }
    AddFrequencyRow(onAdd = actions::add)
    ScanRow(scan, canScan, onScan = actions::scan)
    if (scan is ScanState.Done) ScanResults(scan, stations, onAdd = actions::add)
  }
}

@Composable
private fun StationRow(
  s: Station,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  onEdit: () -> Unit,
  onMove: (Int) -> Unit,
  onRemove: () -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).clickable(onClickLabel = "Rename", onClick = onEdit).padding(vertical = 6.dp)) {
      Text(s.name ?: "${s.f} MHz", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      Text(
        s.f + if (s.label != null && s.rds != null) " · broadcasts ${s.rds}" else "",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    IconAction(AppIcons.ArrowUp, "Move ${s.name ?: s.f} up", onClick = { onMove(-1) }, enabled = canMoveUp)
    IconAction(AppIcons.ArrowDown, "Move ${s.name ?: s.f} down", onClick = { onMove(+1) }, enabled = canMoveDown)
    IconAction(AppIcons.Edit, "Rename ${s.name ?: s.f}", onClick = onEdit)
    IconAction(AppIcons.Close, "Remove ${s.name ?: s.f}", onClick = onRemove)
  }
}

@Composable
private fun RenameRow(s: Station, onSave: (String) -> Unit) {
  var text by rememberSaveable(s.f) { mutableStateOf(s.label ?: s.rds.orEmpty()) }
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = text, onValueChange = { text = it.take(30) }, singleLine = true,
        label = { Text("Name for ${s.f}") }, modifier = Modifier.weight(1f),
      )
      TextButton(onClick = { onSave(text) }) { Text("Save") }
    }
    if (s.rds != null) Hint("Empty = ${s.rds}")
  }
}

@Composable
private fun AddFrequencyRow(onAdd: (String) -> Unit) {
  var text by rememberSaveable { mutableStateOf("") }
  val f = Stations.normalize(text)
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    OutlinedTextField(
      value = text,
      onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' }.take(5) },
      label = { Text("Add frequency (MHz)") },
      placeholder = { Text("e.g. 91.9") },
      singleLine = true,
      isError = text.isNotEmpty() && f == null,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      modifier = Modifier.weight(1f),
    )
    Button(onClick = { onAdd(f!!); text = "" }, enabled = f != null, modifier = Modifier.padding(start = 8.dp)) { Text("Add") }
  }
}

@Composable
private fun ScanRow(scan: ScanState, canScan: Boolean, onScan: () -> Unit) {
  val scanning = scan == ScanState.Scanning
  Row(verticalAlignment = Alignment.CenterVertically) {
    OutlinedButton(onClick = onScan, enabled = canScan && !scanning) {
      Text(if (scanning) "Scanning…" else "Scan for stations")
    }
    if (!canScan) Hint("Needs the radio running", Modifier.padding(start = 12.dp))
  }
}

@Composable
private fun ScanResults(scan: ScanState.Done, saved: List<Station>, onAdd: (String) -> Unit) {
  val fresh = scan.found.filter { found -> saved.none { it.f == found.f } }
  when {
    scan.found.isEmpty() -> Hint("Nothing found")
    fresh.isEmpty() -> Hint("Nothing new (${scan.found.size} found)")
    else -> {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Hint("Found ${fresh.size} new:")
        TextButton(onClick = { fresh.forEach { onAdd(it.f) } }) { Text("Add all") }
      }
      fresh.forEach { found ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(listOf(found.f, found.ps).filter { it.isNotBlank() }.joinToString("  ·  "), Modifier.weight(1f))
          TextButton(onClick = { onAdd(found.f) }) { Text("Add") }
        }
      }
    }
  }
}
