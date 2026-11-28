package com.example.fmstreamer.ui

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
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.ui.components.Gutter
import com.example.fmstreamer.ui.components.Rule
import com.example.fmstreamer.ui.theme.Numerals
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fmstreamer.radio.EngineConnection
import com.example.fmstreamer.ui.theme.FMStreamerTheme
import com.example.fmstreamer.web.localAddresses

/** The app name and today's date, like the head of a calendar sheet. */
@Composable
internal fun PreviewTopBar(now: Long) = TopBar(now)

@Composable
private fun TopBar(now: Long) {
  val date = remember(now / 60_000) {
    Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM"))
  }
  Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
    Text("FM Streamer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
    Text(date, style = TextStyle(fontFamily = Numerals, fontWeight = FontWeight.Medium, fontSize = 20.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  Rule()
}

class MainActivity : ComponentActivity() {
  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val dark = isSystemInDarkTheme()
      val view = LocalView.current
      SideEffect { WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark }
      FMStreamerTheme(darkTheme = dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainScreen() }
      }
    }
  }

  @Composable
  private fun MainScreen() {
    val stream by viewModel.stream.collectAsStateWithLifecycle()
    val stations by viewModel.stations.collectAsStateWithLifecycle()
    val shizuku by viewModel.shizuku.collectAsStateWithLifecycle()
    val earphones by viewModel.earphones.collectAsStateWithLifecycle()
    val scan by viewModel.scan.collectAsStateWithLifecycle()
    val log by viewModel.log.collectAsStateWithLifecycle()
    val listens by viewModel.listens.collectAsStateWithLifecycle()
    val port by viewModel.port.collectAsStateWithLifecycle()
    val battery by viewModel.battery.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()

    // battery and notification settings change outside the app: re-check on every return
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
      resumes++
      onPauseOrDispose {}
    }
    val device = remember(resumes, earphones) { deviceChecks(earphones) }
    val checks = healthChecks(shizuku, device, healthActions)
    val problems = checks.filter { !it.ok }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding()) {
      TopBar(now)
      ProblemsBlock(problems)
      // a problem leads with its fix; the leaf steps back (muted ink, not transparency)
      Column {
        StatusLeaf(
          stream,
          problemShown = problems.isNotEmpty(),
          listenedTodayMs = listenedToday(listens, now),
          battery = battery,
          onStart = viewModel::startStreaming,
          onStop = viewModel::stopStreaming,
        )
        ChecksSection(checks)
        ListeningSection(listens, now)
        StationsCard(stations, scan, canScan = stream.running && stream.engineConnected, actions = stationActions)
        AddressSection(remember(resumes) { localAddresses() }, port, onPortChange = viewModel::setPort)
        LogSection(log)
      }
      Spacer(Modifier.height(24.dp))
    }
  }

  private val healthActions = object : HealthActions {
    override fun openShizuku() {
      packageManager.getLaunchIntentForPackage(EngineConnection.SHIZUKU_PACKAGE)?.let(::startActivity)
    }
    override fun allowShizuku() = viewModel.allowShizuku()
    override fun retryShizuku() = viewModel.retryShizuku()
    override fun installShizuku() {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${EngineConnection.SHIZUKU_PACKAGE}")))
    }
    override fun fixBattery() {
      startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }
    override fun fixNotifications() {
      if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }
  }

  private val stationActions = object : StationActions {
    override fun add(f: String) = viewModel.addStation(f)
    override fun remove(f: String) = viewModel.removeStation(f)
    override fun move(f: String, delta: Int) = viewModel.moveStation(f, delta)
    override fun rename(f: String, label: String) = viewModel.renameStation(f, label)
    override fun scan() = viewModel.scan()
  }

  private fun deviceChecks(earphones: Boolean) = DeviceChecks(
    earphones = earphones,
    battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
    notifications = Build.VERSION.SDK_INT < 33 ||
      checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
  )
}
