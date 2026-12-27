package com.example.fmstreamer.service

import com.example.fmstreamer.AppContainer
import com.example.fmstreamer.audio.AacEncoder
import com.example.fmstreamer.audio.StreamFormat
import com.example.fmstreamer.web.HttpServer
import com.example.fmstreamer.web.LOOPBACK
import com.example.fmstreamer.web.WebApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

/**
 * Everything that runs while streaming is on: the web server, the encoder, the watchdog and the
 * shared [StreamState]. [run] owns all of it; cancelling it stops it all and turns the radio off.
 */
class StreamController(private val app: AppContainer) {
  private val radio = app.radio
  private val log = app.log
  private val format = MutableStateFlow<StreamFormat?>(null)

  suspend fun run(): Unit = app.runLock.withLock { // a restart waits for the previous run's teardown
    app.engine.open()
    try {
      supervisorScope { // one job failing (logged by the caller's handler) doesn't stop the others
        launch { publishState() }
        launch { serve() }
        launch { encodeWhileConnected() }
        launch { followEngine() }
        launch { pollRadio() }
        launch { logListens() }
        launch { app.tailscale.run(app.settings.port) }
        launch { app.dataMeter.run() }
        launch { Watchdog(app.engine, radio, app.audio, app.live, app.settings, log).run() }
        awaitCancellation()
      }
    } finally {
      withContext(NonCancellable) {
        radio.stop()
        withContext(Dispatchers.IO) { app.listens.closeIdle(all = true) }
      }
      app.engine.close()
      app.state.value = StreamState(running = false, stations = app.stations.all.value)
    }
  }

  /**
   * Serves the page and stream on 127.0.0.1 (for the in-app Tailscale node) and on the phone's
   * Wi-Fi address, never on mobile data. Each moves to a new port whenever it's changed. The two
   * are separate so Wi-Fi coming and going doesn't cut off listeners who come through Tailscale.
   */
  private suspend fun serve() = coroutineScope {
    val api = WebApi(app.webAssets, app.audio, radio, app.battery, app.listens, app.state, ::onListener, app.users, app.log)
    launch { serveOn(api, flowOf(listOf(LOOPBACK)), "this phone") }
    launch { serveOn(api, app.network.wifiAddresses(), "Wi-Fi") }
  }

  private suspend fun serveOn(api: WebApi, addresses: Flow<List<InetAddress>>, where: String) {
    combine(app.settings.port, addresses) { port, a -> port to a }.collectLatest { (port, a) ->
      if (a.isEmpty()) return@collectLatest // Wi-Fi off: nothing to listen on
      // Try again after a failure (the port taken for a moment, a Wi-Fi address not usable yet),
      // logging only the first one so a lasting problem doesn't fill the event log.
      var failed = false
      while (true) {
        try {
          HttpServer(port, a, api::route).serve()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (!failed) log.add("web server failed on $where, port $port: ${e.message} (trying again every ${SERVER_RETRY_MS / 1000} s)")
          failed = true
        }
        delay(SERVER_RETRY_MS)
      }
    }
  }

  /** A player connected: if the radio was switched off, turn it back on. */
  private suspend fun onListener() {
    if (!app.settings.radioWanted.value) radio.turnOn("a listener connected")
  }

  /**
   * Encodes the engine's audio for as long as each engine connection lasts; if the encoder fails,
   * starts a new one on a fresh audio pipe. On mobile data it encodes HE-AAC at [MOBILE_BITRATE];
   * switching between that and Wi-Fi's AAC-LC ends every player's stream so the page reconnects
   * on the new format.
   */
  private suspend fun encodeWhileConnected() {
    var lastMobile: Boolean? = null
    combine(app.engine.engine, app.network.mobileData()) { e, mobile -> e to mobile }.collectLatest { (e, mobile) ->
      if (mobile != lastMobile) {
        if (lastMobile != null || mobile) log.add(if (mobile) "on mobile data: streaming HE-AAC at ${MOBILE_BITRATE / 1000} kbps" else "on Wi-Fi: streaming at ${BITRATE / 1000} kbps")
        if (lastMobile != null) app.live.newFormat()
        lastMobile = mobile
      }
      if (e == null) return@collectLatest
      // a new encoder on a fresh pipe; the change is a short gap, and the page plays on
      val encoder = if (mobile) AacEncoder(MOBILE_BITRATE, highEfficiency = true) else AacEncoder(BITRATE)
      while (true) {
        val pcm = withContext(Dispatchers.IO) { runCatching { e.audio() }.getOrNull() } ?: return@collectLatest
        try {
          encoder.encode(pcm, app.live) { format.value = it }
        } catch (c: CancellationException) {
          throw c
        } catch (t: Exception) {
          log.add("encoder failed (${t.message}), restarting it")
        } finally {
          format.value = null // nothing is being encoded now
        }
        delay(ENCODER_RETRY_MS)
      }
    }
  }

  /** Reacts to Shizuku (and so the engine) coming and going. */
  private suspend fun followEngine() {
    var connected = false
    app.engine.engine.map { it != null }.distinctUntilChanged().collect { up ->
      if (up == connected) return@collect
      connected = up
      if (up) {
        log.add("Shizuku engine connected")
        radio.stopStockFmApp() // it would otherwise hold the tuner and audio path
        if (app.settings.radioWanted.value) radio.start()
      } else {
        log.add("radio engine disconnected (Shizuku stopped, or the engine died): no radio until it reconnects")
        app.live.clear()
        radio.refresh()
      }
    }
  }

  /**
   * Tells the listening history which station is on air, and ends listens whose device has gone.
   * Unsaved stations show only their frequency ("91.9 MHz"): the name a station broadcasts often scrolls word
   * by word. The history keeps one entry per frequency, so a saved name that changes (a rename,
   * or the remembered broadcast name) updates that entry instead of adding one.
   */
  private suspend fun logListens() = coroutineScope {
    launch {
      app.state.map { s ->
        val f = s.radio.frequency?.takeIf { s.radio.on }
        f to (f?.let { s.stations.firstOrNull { st -> st.f == it }?.name?.let { name -> "$name ($it)" } ?: "$it MHz" } ?: "")
      }
        .distinctUntilChanged()
        .collect { (f, label) -> app.listens.stationChanged(f, label) }
    }
    while (true) {
      delay(LISTENS_SWEEP_MS)
      withContext(Dispatchers.IO) { app.listens.closeIdle() }
    }
  }

  /** Keeps the station name and song current for the page and the app. */
  private suspend fun pollRadio() {
    while (true) {
      radio.refresh()
      delay(POLL_MS)
    }
  }

  private suspend fun publishState() {
    val live: Flow<Boolean> = flow {
      while (true) {
        emit(System.currentTimeMillis() - app.live.lastFrameAt < Watchdog.LIVE_MS)
        delay(POLL_MS)
      }
    }.distinctUntilChanged()
    val device = combine(app.engine.engine, app.antenna.changes(), live, app.network.mobileData(), format) { e, antenna, flowing, mobile, format ->
      Device(e != null, antenna, flowing, mobile, format)
    }
    combine(device, radio.status, app.settings.radioWanted, app.audio.listeners, app.stations.all) { d, status, wanted, listeners, stations ->
      StreamState(
        running = true,
        engineConnected = d.engine,
        antenna = d.antenna,
        live = d.live,
        mobileData = d.mobileData,
        radio = status,
        radioWanted = wanted,
        listeners = listeners,
        stations = stations,
        format = d.format,
      )
    }.collect { app.state.value = it }
  }

  private data class Device(val engine: Boolean, val antenna: Boolean, val live: Boolean, val mobileData: Boolean, val format: StreamFormat?)

  companion object {
    /** AAC bitrate of the live stream (~58 MB per hour per listener). */
    const val BITRATE = 128_000
    /**
     * Bitrate on mobile data, as HE-AAC (~29 MB per hour per listener). Over 4G through Tailscale
     * the phone delivered only about 112 kbps, too little for [BITRATE]. HE-AAC keeps the high
     * frequencies that AAC-LC at this bitrate would cut.
     */
    const val MOBILE_BITRATE = 64_000
    private const val POLL_MS = 2_000L
    private const val ENCODER_RETRY_MS = 1_000L
    private const val SERVER_RETRY_MS = 5_000L
    private const val LISTENS_SWEEP_MS = 10_000L
  }
}
