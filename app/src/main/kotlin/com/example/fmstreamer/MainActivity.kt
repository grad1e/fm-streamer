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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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

      Section("Shizuku", badge = if (direct) "Active" else "Needed", good = direct) {
        Hint("Lets FM Streamer run the phone's radio itself. Without it there's no radio.")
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
            Hint("After every reboot: open Shizuku → Start (via Wireless debugging, on Wi-Fi).")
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

      StationsSection(running && direct)

      var showLog by remember { mutableStateOf(false) }
      Section("Log", expanded = showLog, onToggle = { showLog = !showLog }) {
        val log = StreamService.logFile(this@MainActivity).takeIf { it.exists() }?.readLines()?.takeLast(15).orEmpty()
        log.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
      }
    }
  }

  @Composable
  private fun StatusCard(running: Boolean, earphones: Boolean, direct: Boolean, st: JSONObject?, changed: () -> Unit) {
    val radioOn = st?.optBoolean("radioOn") == true
    val station = st?.optString("station")?.takeIf { it.isNotEmpty() && it != "null" }
    val freq = st?.optString("frequency")?.takeIf { it.isNotEmpty() && it != "null" }
    val song = st?.optString("song")?.takeIf { it.isNotEmpty() && it != "null" }
    val listeners = st?.optInt("listeners") ?: 0
    val (headline, ok) = when {
      !running -> "Stopped" to false
      !direct -> "Waiting for Shizuku" to false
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
          !direct -> Text("Start Shizuku (below) so the radio can run.")
          !earphones -> Text("Plug the wired earphones back in: they're the FM antenna.", color = MaterialTheme.colorScheme.error)
          radioOn -> {
            Text(listOfNotNull(station, freq?.let { "$it FM" }).joinToString(" · ").ifEmpty { "…" },
              style = MaterialTheme.typography.titleMedium)
            song?.let { Text(it, color = LocalContentColor.current.copy(alpha = 0.85f)) }
          }
          else -> Text("Turns on when someone presses Play on the web page.")
        }
        if (running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

  /** The stations on the web page: scan, add, rename, reorder, remove. */
  @Composable
  private fun StationsSection(radioReady: Boolean) {
    val store = remember { Stations(applicationContext) }
    var version by remember { mutableIntStateOf(0) }
    val changed = { version++ }
    val list = remember(version) { store.all() }
    var editing by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    val scope = rememberCoroutineScope()

    Section("Stations", badge = "${list.size}") {
      if (list.isEmpty()) Hint("No stations yet. Scan, or add a frequency below.")
      list.forEachIndexed { i, s ->
        if (editing == s.f) {
          var text by remember { mutableStateOf(s.label ?: s.rds.orEmpty()) }
          Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = text, onValueChange = { text = it.take(30) }, singleLine = true,
              label = { Text("Name for ${s.f}") }, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { store.rename(s.f, text); editing = null; changed() }) { Text("Save") }
          }
          if (s.rds != null) Hint("Leave empty to use the name it broadcasts: ${s.rds}")
        } else {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { editing = s.f }) {
              Text(s.name ?: "${s.f} FM", fontWeight = FontWeight.Medium)
              Text(s.f + if (s.label != null && s.rds != null) " · broadcasts ${s.rds}" else "", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SmallButton("↑", enabled = i > 0) { store.move(s.f, -1); changed() }
            SmallButton("↓", enabled = i < list.size - 1) { store.move(s.f, +1); changed() }
            SmallButton("✎") { editing = s.f }
            SmallButton("✕") { store.remove(s.f); changed() }
          }
        }
      }
      AddFrequency { f -> store.add(f); changed() }

      Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
          enabled = radioReady && !scanning,
          onClick = {
            scanning = true
            scope.launch {
              found = withContext(Dispatchers.IO) { StreamService.scan() }
              scanning = false
              changed() // scanning learns broadcast names
            }
          },
        ) { Text(if (scanning) "Scanning…" else "Scan for stations") }
        if (!radioReady) Hint("  Needs streaming on and Shizuku running")
      }
      found?.let { results ->
        val fresh = results.filter { (f, _) -> list.none { it.f == f } }
        when {
          results.isEmpty() -> Hint("Nothing found. Check the earphones are plugged in (they're the antenna).")
          fresh.isEmpty() -> Hint("Found ${results.size} stations, all already in the list.")
          else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Hint("Found ${fresh.size} new:")
              TextButton(onClick = { fresh.forEach { store.add(it.first) }; changed() }) { Text("Add all") }
            }
            fresh.forEach { (f, ps) ->
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(f, ps).filter { it.isNotBlank() }.joinToString("  ·  "), Modifier.weight(1f))
                TextButton(onClick = { store.add(f); changed() }) { Text("Add") }
              }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun SmallButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
      modifier = Modifier.padding(0.dp)) { Text(label, fontSize = 18.sp) }
  }

  @Composable
  private fun AddFrequency(add: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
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
      Button(onClick = { add(f!!); text = "" }, enabled = f != null, modifier = Modifier.padding(start = 8.dp)) { Text("Add") }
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
