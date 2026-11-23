package com.example.fmstreamer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.ui.theme.FMStreamerTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      FMStreamerTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SetupScreen() }
      }
    }
  }

  @Composable
  private fun SetupScreen() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick // re-read the checks every 2s

    val pm = getSystemService(PowerManager::class.java)
    val files = Environment.isExternalStorageManager()
    val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val audio = checkSelfPermission(audioPerm) == PackageManager.PERMISSION_GRANTED
    val access = FmControlService.instance != null
    val battery = pm.isIgnoringBatteryOptimizations(packageName)
    val notif = Build.VERSION.SDK_INT < 33 ||
      checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val log = StreamService.logFile(this).takeIf { it.exists() }?.readLines()?.takeLast(12).orEmpty()

    Column(
      Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text("FM Streamer", style = MaterialTheme.typography.headlineMedium)
      val running = StreamService.isRunning
      val earphones = StreamService.earphonesConnected(this@MainActivity)
      Text(
        when {
          !running -> "○ Stopped: radio, recording and web page are off"
          !earphones -> "⚠ Earphones unplugged: plug them back in (they're the FM antenna)"
          else -> "● Streaming" + (if (DirectRadio.engine != null) " (direct)" else " (via FM app)") +
            " · ${StreamService.listenersText(StreamService.listenerCount)}"
        },
        color = if (running && earphones) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
      )
      if (running) {
        Button(
          onClick = { StreamService.stopAll(this@MainActivity); tick++ },
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
          modifier = Modifier.fillMaxWidth(),
        ) { Text("Stop streaming") }
      } else {
        Button(onClick = { StreamService.start(this@MainActivity); tick++ }, Modifier.fillMaxWidth()) {
          Text("Start streaming")
        }
      }
      Text("Streams the FM Radio app's live recording. Open one of these in VLC or a browser:")
      val port = StreamService.port(this@MainActivity)
      StreamService.addresses().forEach { Text("http://$it:$port/", fontFamily = FontFamily.Monospace) }
      PortSetting(port)

      Text("Setup", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
      Check("Shizuku: direct FM mode (instant station changes, no FM app)", DirectRadio.engine != null) {
        when {
          DirectRadio.needsPermission() -> rikka.shizuku.Shizuku.requestPermission(3)
          DirectRadio.shizukuRunning() -> { DirectRadio.bind(applicationContext) }
          else -> packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
        }
      }
      Text(
        "Without Shizuku (e.g. right after a reboot) the app falls back to driving the FM app, " +
          "which needs the items below. Start Shizuku from its app (Wireless debugging) to switch back.",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Check("Music and audio (read recordings to stream)", audio) {
        requestPermissions(arrayOf(audioPerm), 2)
      }
      Check("All files access (optional; not needed)", files) {
        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
      }
      Check("Accessibility service (press FM app buttons)", access) {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
      }
      Check("Battery: unrestricted", battery) {
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
      }
      Check("Notifications", notif) {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
      }
      Text(
        "If the accessibility toggle is greyed out: App info → ⋮ → Allow restricted settings. " +
          "Also turn on Developer options → Stay awake, and keep wired earphones plugged in (antenna).",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Text("Log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
      log.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
    }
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
  private fun Check(label: String, ok: Boolean, fix: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text((if (ok) "✅ " else "⚠️ ") + label, Modifier.weight(1f))
      if (!ok) OutlinedButton(onClick = fix) { Text("Fix") }
    }
  }
}
