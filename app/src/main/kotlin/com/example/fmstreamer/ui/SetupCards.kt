package com.example.fmstreamer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.ui.components.Check
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section

/** Where the web page is, and its port. */
@Composable
fun AddressCard(addresses: List<String>, port: Int, onPortChange: (Int) -> Unit, modifier: Modifier = Modifier) {
  Section("Web address", modifier) {
    addresses.forEach { Text("http://$it:$port/", fontFamily = FontFamily.Monospace) }
    PortField(port, onPortChange)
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
      supportingText = { if (!valid) Text("1024–65535") },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      modifier = Modifier.weight(1f),
    )
    Button(onClick = { onSave(value!!) }, enabled = valid && value != current, modifier = Modifier.padding(start = 8.dp)) {
      Text("Save")
    }
  }
}

/** Shizuku lets the app run the radio; without it there's none. */
@Composable
fun ShizukuCard(
  status: ShizukuStatus,
  onOpenShizuku: () -> Unit,
  onAllow: () -> Unit,
  onRetry: () -> Unit,
  onInstall: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val active = status == ShizukuStatus.ACTIVE
  Section("Shizuku", modifier, badge = if (active) "Active" else "Needed", good = active) {
    when (status) {
      ShizukuStatus.ACTIVE -> Check("Shizuku running and allowed", ok = true)
      ShizukuStatus.CONNECTING -> Check("Shizuku running, connecting…", ok = false, action = "Retry", onFix = onRetry)
      ShizukuStatus.NEEDS_PERMISSION -> Check("Allow FM Streamer in Shizuku", ok = false, action = "Allow", onFix = onAllow)
      ShizukuStatus.NOT_RUNNING -> {
        Check("Shizuku isn't running", ok = false, action = "Open", onFix = onOpenShizuku)
        Hint("Open Shizuku → Start (Wireless debugging)")
      }
      ShizukuStatus.NOT_INSTALLED -> Check("Install Shizuku", ok = false, action = "Get it", onFix = onInstall)
    }
  }
}

/** Phone settings the streaming depends on. */
data class DeviceChecks(val earphones: Boolean, val battery: Boolean, val notifications: Boolean)

@Composable
fun ChecksCard(
  checks: DeviceChecks,
  onFixBattery: () -> Unit,
  onFixNotifications: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Section("Always needed", modifier) {
    Check("Wired earphones plugged in (the FM antenna)", checks.earphones, action = null)
    Check("Battery: unrestricted (keeps it running)", checks.battery, onFix = onFixBattery)
    Check("Notifications (status and Stop button)", checks.notifications, onFix = onFixNotifications)
  }
}

@Composable
fun LogCard(lines: List<String>, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  Section("Log", modifier, expanded = open, onToggle = { open = !open }) {
    lines.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
  }
}
