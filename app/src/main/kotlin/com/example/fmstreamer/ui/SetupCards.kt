package com.example.fmstreamer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.ui.components.CheckRow
import com.example.fmstreamer.ui.components.Gutter
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Rule
import com.example.fmstreamer.ui.components.Section

/** Phone settings the streaming depends on. */
data class DeviceChecks(val earphones: Boolean, val battery: Boolean, val notifications: Boolean)

/** One thing the streaming needs, with its fix when it isn't met. */
data class HealthCheck(
  val label: String,
  val ok: Boolean,
  val detail: String? = null,
  val action: String? = null,
  val onFix: () -> Unit = {},
)

/** Fixes the checks can call. */
interface HealthActions {
  fun openShizuku()
  fun allowShizuku()
  fun retryShizuku()
  fun installShizuku()
  fun fixBattery()
  fun fixNotifications()
}

fun healthChecks(shizuku: ShizukuStatus, device: DeviceChecks, actions: HealthActions): List<HealthCheck> = listOf(
  when (shizuku) {
    ShizukuStatus.ACTIVE -> HealthCheck("Shizuku running and allowed", ok = true)
    ShizukuStatus.CONNECTING -> HealthCheck("Shizuku", ok = false, detail = "Running; connecting to it…", action = "Retry", onFix = actions::retryShizuku)
    ShizukuStatus.NEEDS_PERMISSION -> HealthCheck("Shizuku", ok = false, detail = "Allow FM Streamer in Shizuku.", action = "Allow", onFix = actions::allowShizuku)
    ShizukuStatus.NOT_RUNNING -> HealthCheck("Shizuku isn't running", ok = false, detail = "Open Shizuku and tap Start (wireless debugging).", action = "Open", onFix = actions::openShizuku)
    ShizukuStatus.NOT_INSTALLED -> HealthCheck("Shizuku isn't installed", ok = false, detail = "The radio needs it to run.", action = "Get it", onFix = actions::installShizuku)
  },
  HealthCheck(
    if (device.earphones) "Wired earphones in (the antenna)" else "Earphones unplugged",
    ok = device.earphones,
    detail = "Plug wired earphones in: they're the FM antenna.",
  ),
  HealthCheck(
    if (device.battery) "Battery use unrestricted" else "Battery use is restricted",
    ok = device.battery,
    detail = "Android may stop the radio in the background.",
    action = "Change",
    onFix = actions::fixBattery,
  ),
  HealthCheck(
    if (device.notifications) "Notifications allowed" else "Notifications are off",
    ok = device.notifications,
    detail = "The notification shows the status and a Stop button.",
    action = "Allow",
    onFix = actions::fixNotifications,
  ),
)

/** Failed checks lead the screen, each with its fix. Shows nothing when all is well. */
@Composable
fun ProblemsBlock(problems: List<HealthCheck>, modifier: Modifier = Modifier) {
  if (problems.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  Column(modifier.fillMaxWidth().background(colors.error.copy(alpha = 0.08f))) {
    Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
      problems.forEach { CheckRow(it.label, ok = false, detail = it.detail, action = it.action, onFix = it.onFix) }
    }
    Rule()
  }
}

/** One line when everything is fine; tap for the full list. */
@Composable
fun ChecksSection(checks: List<HealthCheck>, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  val failing = checks.count { !it.ok }
  Section(
    if (failing == 0) "All checks fine" else "Checks",
    modifier,
    badge = if (failing == 0) "${checks.size} of ${checks.size}" else "$failing need${if (failing == 1) "s" else ""} attention",
    alert = failing > 0,
    expanded = open,
    onToggle = { open = !open },
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
      checks.forEach { CheckRow(it.label, it.ok, detail = it.detail, action = it.action, onFix = it.onFix) }
    }
  }
}

/** Where the web page is; the port is changed behind a button. */
@Composable
fun AddressSection(addresses: List<String>, port: Int, onPortChange: (Int) -> Unit, modifier: Modifier = Modifier) {
  var editing by remember { mutableStateOf(false) }
  Section("Web page", modifier) {
    if (addresses.isEmpty()) Hint("No Wi-Fi address. Connect the phone to Wi-Fi.")
    SelectionContainer {
      Column { addresses.forEach { Text("http://$it:$port/", style = MaterialTheme.typography.titleMedium) } }
    }
    if (editing) PortField(port, onSave = { onPortChange(it); editing = false })
    else TextButton(onClick = { editing = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
      Text("Change port ($port)")
    }
  }
}

@Composable
private fun PortField(current: Int, onSave: (Int) -> Unit) {
  var text by remember(current) { mutableStateOf(current.toString()) }
  val value = text.toIntOrNull()
  val valid = value != null && value in 1024..65535
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    OutlinedTextField(
      value = text,
      onValueChange = { text = it.filter(Char::isDigit).take(5) },
      label = { Text("Port") },
      singleLine = true,
      isError = !valid,
      supportingText = { if (!valid) Text("1024 to 65535") },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      modifier = Modifier.weight(1f),
    )
    Button(onClick = { onSave(value!!) }, enabled = valid && value != current, modifier = Modifier.padding(start = 8.dp)) {
      Text("Save")
    }
  }
}

@Composable
fun LogSection(lines: List<String>, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  Section("Log", modifier, badge = "${lines.size} recent", expanded = open, onToggle = { open = !open }) {
    if (lines.isEmpty()) Hint("Nothing has happened yet.")
    SelectionContainer {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.asReversed().forEach {
          Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
      }
    }
  }
}
