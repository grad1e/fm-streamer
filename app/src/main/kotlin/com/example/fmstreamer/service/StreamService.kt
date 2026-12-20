package com.example.fmstreamer.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.fmstreamer.AppContainer
import com.example.fmstreamer.appContainer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service: keeps streaming alive. It only owns the Android side (foreground
 * notification, wake locks); [StreamController] does the work for as long as the service lives.
 */
class StreamService : LifecycleService() {
  private lateinit var app: AppContainer
  private lateinit var notification: StreamNotification
  private lateinit var locks: WakeLocks

  override fun onCreate() {
    super.onCreate()
    app = appContainer
    notification = StreamNotification(this)
    locks = WakeLocks(this)
    ServiceCompat.startForeground(
      this, StreamNotification.ID, notification.build(app.state.value, app.settings.port.value),
      ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
    )
    app.log.add("service started")
    val onFailure = CoroutineExceptionHandler { _, e -> app.log.add("internal error: $e") }
    lifecycleScope.launch(onFailure) { StreamController(app).run() }
    lifecycleScope.launch {
      combine(
        app.state.map { listOf(it.engineConnected, it.antenna, it.listeners, it.radio.frequency, it.radio.ps) }.distinctUntilChanged(),
        app.settings.port,
        app.network.wifiAddresses().map { list -> list.mapNotNull { it.hostAddress } },
        // who: the open listens, by signed-in username or else the device
        app.listens.all.map { all -> all.filter { it.end == null }.map { it.user ?: it.device }.distinct() }.distinctUntilChanged(),
      ) { _, port, addresses, who -> Triple(port, addresses, who) }
        .collect { (port, addresses, who) -> notification.show(app.state.value, port, addresses, who) }
    }
    lifecycleScope.launch {
      app.state.map { it.radio.on }.distinctUntilChanged().collect(locks::hold)
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    if (intent?.action == ACTION_STOP) {
      app.log.add("stopped from notification")
      stop(this)
      return START_NOT_STICKY
    }
    return START_STICKY
  }

  override fun onDestroy() {
    locks.hold(false)
    app.log.add("service stopped")
    super.onDestroy() // cancels the controller, which turns the radio off
  }

  companion object {
    const val ACTION_STOP = "com.grad1e.fmstreamer.STOP"

    fun start(context: Context) {
      context.appContainer.settings.apply {
        enabled = true
        setRadioWanted(true)
      }
      context.startForegroundService(Intent(context, StreamService::class.java))
    }

    /** Stops everything: the radio, the web page and the watchdog, until started again. */
    fun stop(context: Context) {
      context.appContainer.settings.enabled = false
      context.stopService(Intent(context, StreamService::class.java))
    }

  }
}
