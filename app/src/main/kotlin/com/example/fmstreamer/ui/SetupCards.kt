package com.example.fmstreamer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.web.TailnetStatus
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
  var open by rememberSaveable { mutableStateOf(false) }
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

/**
 * The app's own Tailscale node: whether the phone is signed in, its address in the tailnet, and
 * Sign in / Sign out. The page is reachable at that address over Wi-Fi or 4G, so a reverse proxy
 * in the tailnet can give it a domain.
 */
@Composable
fun TailscaleSection(
  status: TailnetStatus,
  action: TailnetAction,
  onSignIn: () -> Unit,
  onSignOut: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var confirmSignOut by rememberSaveable { mutableStateOf(false) }
  val badge = when {
    status.signedIn -> "connected"
    status.state == "NeedsLogin" -> "signed out"
    status.state == "Stopped" -> "off"
    else -> null
  }
  Section("Tailscale", modifier, badge = badge) {
    when {
      status.signedIn -> {
        status.account?.let { Text("Signed in as $it", style = MaterialTheme.typography.bodyLarge) }
        status.ip?.let { ip ->
          Column {
            SelectionContainer { Text("http://$ip/", style = MaterialTheme.typography.titleMedium) }
            Hint("Point a reverse proxy in your tailnet here to give the page your own domain. Works over Wi-Fi and 4G.")
          }
        }
        OutlinedButton(onClick = { confirmSignOut = true }, enabled = !action.busy) {
          Text(if (action.busy) "Signing out…" else "Sign out")
        }
      }
      status.state == "NeedsLogin" -> {
        Hint("Sign in so the page can be reached from your tailnet, even when the home Wi-Fi is down.")
        Button(onClick = onSignIn, enabled = !action.busy) {
          Text(if (action.busy) "Opening sign-in…" else "Sign in to Tailscale")
        }
      }
      status.state == "NeedsMachineAuth" -> Hint("Signed in. Approve this phone in the Tailscale admin console.")
      status.state == "Stopped" -> Hint("Tailscale runs while streaming. Start streaming to sign in.")
      else -> Hint("Connecting to Tailscale…")
    }
    action.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
  }
  if (confirmSignOut) {
    AlertDialog(
      onDismissRequest = { confirmSignOut = false },
      title = { Text("Sign out of Tailscale?") },
      text = { Text("The page stops working through your tailnet and your domain until you sign in again. The home Wi-Fi address keeps working.") },
      confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") } },
      dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
    )
  }
}

/** The family link: the full address with the family key, or only its end until the domain is known. */
fun familyLink(address: String, key: String): String =
  if (address.isBlank()) "/?key=$key" else "https://$address/?key=$key"

/**
 * The family link, which opens the page from the internet: make it, share it, or replace it when
 * it may have leaked (the old one stops working at once). The domain is typed in once, since the
 * reverse proxy that gives the page its domain is outside the app.
 */
@Composable
fun FamilyLinkSection(
  key: String?,
  address: String,
  onNewKey: () -> Unit,
  onAddressChange: (String) -> Unit,
  onShare: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var confirmNew by rememberSaveable { mutableStateOf(false) }
  Section("Family link", modifier, badge = if (key == null) "not made" else null) {
    if (key == null) {
      Hint("From the internet, the page only opens with this link. Until you make it, the page is closed to the internet. On the home Wi-Fi it works without a link.")
      Button(onClick = onNewKey) { Text("Make a family link") }
    } else {
      Column {
        SelectionContainer { Text(familyLink(address, key), style = MaterialTheme.typography.titleMedium) }
        Hint("Send it to the family. Each phone opens it once and is then let in. Home Wi-Fi needs no link.")
      }
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { onShare(familyLink(address, key)) }, enabled = address.isNotBlank()) { Text("Share link") }
        OutlinedButton(onClick = { confirmNew = true }) { Text("New link") }
      }
    }
    DomainField(address, onAddressChange)
  }
  if (confirmNew) {
    AlertDialog(
      onDismissRequest = { confirmNew = false },
      title = { Text("Make a new family link?") },
      text = { Text("The old link stops working at once. Everyone using it from the internet, the family too, is cut off until they open the new link.") },
      confirmButton = { TextButton(onClick = { confirmNew = false; onNewKey() }) { Text("Make new link") } },
      dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Cancel") } },
    )
  }
}

/** The page's domain, for the family link. Accepts a pasted address and keeps only the domain. */
@Composable
private fun DomainField(current: String, onSave: (String) -> Unit) {
  var text by rememberSaveable(current) { mutableStateOf(current) }
  val value = text.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
  val valid = value.isEmpty() || DOMAIN.matches(value)
  val changed = valid && value != current
  val focus = LocalFocusManager.current
  val save = {
    if (changed) onSave(value)
    focus.clearFocus()
  }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
    OutlinedTextField(
      value = text,
      onValueChange = { text = it.take(253) },
      label = { Text("Your domain") },
      singleLine = true,
      isError = !valid,
      supportingText = { Text(if (valid) "Where the page opens from the internet, such as radio.example.com." else "Type a domain such as radio.example.com.") },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { save() }),
      modifier = Modifier.weight(1f),
    )
    Button(onClick = save, enabled = changed, modifier = Modifier.padding(start = 12.dp, top = 8.dp).heightIn(min = 48.dp)) {
      Text("Save")
    }
  }
}

private val DOMAIN = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+(:\\d{1,5})?")

/** Where the web page is on the home Wi-Fi, and the port it uses, editable in place. */
@Composable
fun AddressSection(addresses: List<String>, port: Int, onPortChange: (Int) -> Unit, modifier: Modifier = Modifier) {
  Section("Web page", modifier) {
    if (addresses.isEmpty()) Hint("No Wi-Fi address. Connect the phone to Wi-Fi.")
    SelectionContainer {
      Column { addresses.forEach { Text("http://$it:$port/", style = MaterialTheme.typography.titleMedium) } }
    }
    PortField(port, onPortChange)
  }
}

/**
 * The port, always visible as a field. Save appears active only for a new, valid port; the
 * keyboard's Done key saves too.
 */
@Composable
private fun PortField(current: Int, onSave: (Int) -> Unit) {
  var text by rememberSaveable(current) { mutableStateOf(current.toString()) }
  val value = text.toIntOrNull()
  val valid = value != null && value in 1024..65535
  val changed = valid && value != current
  val focus = LocalFocusManager.current
  val save = {
    if (changed) onSave(value!!)
    focus.clearFocus()
  }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
    OutlinedTextField(
      value = text,
      onValueChange = { text = it.filter(Char::isDigit).take(5) },
      label = { Text("Port") },
      singleLine = true,
      isError = !valid,
      supportingText = {
        Text(
          when {
            !valid -> "Use a number from 1024 to 65535."
            changed -> "Saving restarts the web page. Anyone listening on the old address loses the sound."
            else -> "The number after the colon in the address."
          },
        )
      },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { save() }),
      modifier = Modifier.weight(1f),
    )
    Button(onClick = save, enabled = changed, modifier = Modifier.padding(start = 12.dp, top = 8.dp).heightIn(min = 48.dp)) {
      Text("Save")
    }
  }
}

@Composable
fun LogSection(lines: List<String>, modifier: Modifier = Modifier) {
  Section("Recent events", modifier, badge = "newest first") {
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
