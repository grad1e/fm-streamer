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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fmstreamer.radio.EngineConnection
import com.example.fmstreamer.ui.theme.FMStreamerTheme
import com.example.fmstreamer.web.localAddresses

class MainActivity : ComponentActivity() {
  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      FMStreamerTheme {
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

    // battery and notification settings change outside the app: re-check on every return
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
      resumes++
      onPauseOrDispose {}
    }
    val checks = remember(resumes, earphones) { deviceChecks(earphones) }

    Column(
      Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text("FM Streamer", style = MaterialTheme.typography.headlineMedium)
      StatusCard(stream, onStart = viewModel::startStreaming, onStop = viewModel::stopStreaming)
      AddressCard(remember(resumes) { localAddresses() }, port, onPortChange = viewModel::setPort)
      ShizukuCard(
        shizuku,
        onOpenShizuku = { packageManager.getLaunchIntentForPackage(EngineConnection.SHIZUKU_PACKAGE)?.let(::startActivity) },
        onAllow = viewModel::allowShizuku,
        onRetry = viewModel::retryShizuku,
        onInstall = {
          startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${EngineConnection.SHIZUKU_PACKAGE}")))
        },
      )
      ChecksCard(
        checks,
        onFixBattery = {
          startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        },
        onFixNotifications = {
          if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        },
      )
      StationsCard(
        stations,
        scan,
        canScan = stream.running && stream.engineConnected,
        actions = stationActions,
      )
      ListeningCard(listens)
      LogCard(log)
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
