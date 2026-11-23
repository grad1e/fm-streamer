package com.example.fmstreamer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.ui.theme.FMStreamerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      FMStreamerTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
      }
    }
  }

  private enum class ShizukuState { ACTIVE, CONNECTING, NEEDS_PERMISSION, NOT_RUNNING, NOT_INSTALLED }

  private fun shizukuState(): ShizukuState = when {
    DirectRadio.engine != null -> ShizukuState.ACTIVE
    DirectRadio.needsPermission() -> ShizukuState.NEEDS_PERMISSION
    DirectRadio.shizukuRunning() -> ShizukuState.CONNECTING
    packageManager.getLaunchIntentForPackage(SHIZUKU_PKG) != null -> ShizukuState.NOT_RUNNING
    else -> ShizukuState.NOT_INSTALLED
  }

  @Composable
  private fun Screen() {
    var tick by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(tick) {
      status = withContext(Dispatchers.Default) { StreamService.status() }
      delay(2_000)
      tick++
    }

    val pm = getSystemService(PowerManager::class.java)
    val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val audio = checkSelfPermission(audioPerm) == PackageManager.PERMISSION_GRANTED
    val access = FmControlService.instance != null
    val battery = pm.isIgnoringBatteryOptimizations(packageName)
    val notif = Build.VERSION.SDK_INT < 33 ||
      checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val earphones = StreamService.earphonesConnected(this)
    val running = StreamService.isRunning
    val shizuku = shizukuState()
    val direct = shizuku == ShizukuState.ACTIVE

    Column(
      Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text("FM Streamer", style = MaterialTheme.typography.headlineMedium)

      StatusCard(running, earphones, direct, status) { tick++ }

      Section("Share with family") {
        Hint("Open in a browser or VLC. Over Tailscale/Funnel, use that address instead.")
        val port = StreamService.port(this@MainActivity)
        StreamService.addresses().forEach { Text("http://$it:$port/", fontFamily = FontFamily.Monospace) }
        PortSetting(port)
      }

      Section("Direct mode", badge = if (direct) "Active" else "Off", good = direct) {
        Hint("Runs the radio itself through Shizuku: live sound, station changes in about 2 s, no FM app or recordings.")
        when (shizuku) {
          ShizukuState.ACTIVE -> Check("Shizuku running and allowed", true, action = "") {}
          ShizukuState.CONNECTING -> Check("Shizuku running, connecting…", false, "Retry") {
            DirectRadio.bind(applicationContext)
          }
          ShizukuState.NEEDS_PERMISSION -> Check("Allow FM Streamer in Shizuku", false, "Allow") {
            rikka.shizuku.Shizuku.requestPermission(3)
          }
          ShizukuState.NOT_RUNNING -> {
            Check("Shizuku isn't running", false, "Open") {
              packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)?.let(::startActivity)
            }
            Hint("After every reboot: open Shizuku → Start (via Wireless debugging, on Wi-Fi). " +
              "Until then the radio runs through the FM app.")
          }
          ShizukuState.NOT_INSTALLED -> Check("Install Shizuku", false, "Get it") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SHIZUKU_PKG")))
          }
        }
      }

      Section("Always needed") {
        Check("Wired earphones plugged in (the FM antenna)", earphones, action = "") {}
        Check("Battery: unrestricted (keeps it running)", battery) {
          startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        Check("Notifications (status and Stop button)", notif) {
          if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Hint("Also: Developer options → Stay awake, and no PIN on this phone so it restarts after a power cut.")
      }

      val fallbackOk = access && audio
      var showFallback by remember { mutableStateOf(false) }
      Section(
        "FM app fallback",
        badge = when { !direct && running -> "In use"; fallbackOk -> "Ready"; else -> "Needs setup" },
        good = fallbackOk,
        expanded = !direct || showFallback,
        onToggle = if (direct) ({ showFallback = !showFallback }) else null,
      ) {
        Hint("Used only while Shizuku isn't running (e.g. right after a reboot): drives the FM app and streams its recording.")
        Check("Accessibility service (presses the FM app's buttons)", access) {
          startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        Check("Music and audio (reads the recordings)", audio) {
          requestPermissions(arrayOf(audioPerm), 2)
        }
        Hint("If the accessibility switch is greyed out: App info → ⋮ → Allow restricted settings.")
      }

      var showLog by remember { mutableStateOf(false) }
      Section("Log", expanded = showLog, onToggle = { showLog = !showLog }) {
        val log = StreamService.logFile(this@MainActivity).takeIf { it.exists() }?.readLines()?.takeLast(15).orEmpty()
        log.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
      }
    }
  }

  @Composable
  private fun StatusCard(running: Boolean, earphones: Boolean, direct: Boolean, st: JSONObject?, changed: () -> Unit) {
    val radioOn = st?.optBoolean("radioOn") == true || (!direct && st?.optBoolean("live") == true)
    val station = st?.optString("station")?.takeIf { it.isNotEmpty() && it != "null" }
    val freq = st?.optString("frequency")?.takeIf { it.isNotEmpty() && it != "null" }
    val song = st?.optString("song")?.takeIf { it.isNotEmpty() && it != "null" }
    val listeners = st?.optInt("listeners") ?: 0
    val (headline, ok) = when {
      !running -> "Stopped" to false
      !earphones -> "Earphones unplugged" to false
      radioOn -> "On air" to true
      else -> "Radio off" to false
    }
    Card(
      colors = if (ok) CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
      ) else CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
      ),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        when {
          !running -> Text("The radio and the web page are off.")
          !earphones -> Text("Plug the wired earphones back in: they're the FM antenna.", color = MaterialTheme.colorScheme.error)
          radioOn -> {
            Text(listOfNotNull(station, freq?.let { "$it FM" }).joinToString(" · ").ifEmpty { "…" },
              style = MaterialTheme.typography.titleMedium)
            song?.let { Text(it, color = LocalContentColor.current.copy(alpha = 0.85f)) }
          }
          else -> Text("Turns on when someone presses Play on the web page.")
        }
        if (running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Pill(if (direct) "Direct mode" else "FM app mode")
          Pill(StreamService.listenersText(listeners))
        }
        if (running) {
          Button(
            onClick = { StreamService.stopAll(this@MainActivity); changed() },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          ) { Text("Stop streaming") }
        } else {
          Button(onClick = { StreamService.start(this@MainActivity); changed() }, Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text("Start streaming")
          }
        }
      }
    }
  }

  @Composable
  private fun Pill(text: String) {
    val fg = LocalContentColor.current
    Surface(shape = RoundedCornerShape(50), color = fg.copy(alpha = 0.15f), contentColor = fg) {
      Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 13.sp)
    }
  }

  @Composable
  private fun Section(
    title: String,
    badge: String? = null,
    good: Boolean = true,
    expanded: Boolean = true,
    onToggle: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
  ) {
    Card(
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          (if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier).fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
          badge?.let {
            Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
              color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
          }
          if (onToggle != null) Text(if (expanded) "  ▲" else "  ▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) content()
      }
    }
  }

  @Composable
  private fun Hint(text: String) {
    Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }

  @Composable
  private fun PortSetting(current: Int) {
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
      Button(
        onClick = { StreamService.setPort(this@MainActivity, value!!) },
        enabled = valid && value != current,
        modifier = Modifier.padding(start = 8.dp),
      ) { Text("Save") }
    }
  }

  @Composable
  private fun Check(label: String, ok: Boolean, action: String = "Fix", fix: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text((if (ok) "✅ " else "⚠️ ") + label, Modifier.weight(1f))
      if (!ok && action.isNotEmpty()) {
        OutlinedButton(onClick = fix) { Text(action) }
      }
    }
  }

  companion object {
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
  }
}
