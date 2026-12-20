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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fmstreamer.radio.EngineConnection
import com.example.fmstreamer.ui.theme.FMStreamerTheme

class MainActivity : ComponentActivity() {
  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      // enableEdgeToEdge() already picks dark or light status-bar icons from the system theme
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
    val battery by viewModel.battery.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val addresses by viewModel.addresses.collectAsStateWithLifecycle()
    val dataUse by viewModel.dataUse.collectAsStateWithLifecycle()
    val dataDays by viewModel.dataDays.collectAsStateWithLifecycle()
    val tailnet by viewModel.tailnet.collectAsStateWithLifecycle()
    val tailnetAction by viewModel.tailnetAction.collectAsStateWithLifecycle()
    val publicAddress by viewModel.publicAddress.collectAsStateWithLifecycle()
    val people by viewModel.people.collectAsStateWithLifecycle()
    val usersAction by viewModel.usersAction.collectAsStateWithLifecycle()

    // battery and notification settings change outside the app: re-check on every return
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
      resumes++
      onPauseOrDispose {}
    }
    val device = remember(resumes, earphones) { deviceChecks(earphones) }
    val checks = remember(shizuku, device) { healthChecks(shizuku, device, healthActions) }
    val problems = checks.count { !it.ok }

    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    AppFrame(page, onPage = { page = it }, problems = problems, listeningNow = stream.listeners, now = now) { shown ->
      when (shown) {
        Page.HOME -> HomePage(stream, checks, listens, now, battery, dataUse, viewModel::startStreaming, viewModel::stopStreaming)
        Page.LISTENING -> ListeningPage(listens, now, dataDays)
        Page.STATIONS -> StationsPage(
          stations, scan,
          scanBlocked = when {
            !stream.running -> "Turn the radio on to scan"
            !stream.engineConnected -> "The radio needs attention (see Home)"
            else -> null
          },
          actions = stationActions,
        )
        Page.USERS -> UsersPage(
          people, publicAddress, usersAction, now,
          listeningNow = listens.filter { it.end == null }.mapNotNullTo(HashSet()) { it.user },
          actions = userActions,
        )
        Page.SETUP -> SetupPage(
          addresses, port, viewModel::setPort,
          tailnet, tailnetAction, onSignIn = { viewModel.signIn(::openUrl) }, onSignOut = viewModel::signOut,
          log,
        )
      }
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

  private val userActions = UserActions(
    add = { name, password -> viewModel.addUser(name, password) },
    newPassword = { id, name, password -> viewModel.newPassword(id, name, password) },
    remove = { viewModel.removeUser(it) },
    share = { text ->
      val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
      runCatching { startActivity(Intent.createChooser(send, "Send the sign-in details")) }
    },
    doneSending = { viewModel.doneSending() },
    setAddress = { viewModel.setPublicAddress(it) },
  )

  private fun openUrl(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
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
