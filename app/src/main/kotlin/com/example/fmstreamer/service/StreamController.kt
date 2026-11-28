package com.example.fmstreamer.service

import com.example.fmstreamer.AppContainer
import com.example.fmstreamer.audio.AacEncoder
import com.example.fmstreamer.web.HttpServer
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything that runs while streaming is on: the web server, the encoder, the watchdog and the
 * shared [StreamState]. [run] owns all of it; cancelling it stops it all and turns the radio off.
 */
class StreamController(private val app: AppContainer) {
  private val radio = app.radio
  private val log = app.log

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

  /** Serves the page and stream, moving to a new port whenever it's changed. */
  private suspend fun serve() {
    val api = WebApi(app.webAssets, app.audio, radio, app.battery, app.listens, app.state, ::onListener)
    app.settings.port.collectLatest { port ->
      try {
        HttpServer(port, api::route).serve()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log.add("web server failed on port $port: ${e.message}")
      }
    }
  }

  /** A player connected: if the radio was switched off, turn it back on. */
  private suspend fun onListener() {
    if (!app.settings.radioWanted.value) radio.turnOn("a listener connected")
  }

  /**
   * Encodes the engine's audio for as long as each engine connection lasts; if the encoder fails,
   * starts a new one on a fresh audio pipe.
   */
  private suspend fun encodeWhileConnected() {
    val encoder = AacEncoder(BITRATE)
    app.engine.engine.collectLatest { e ->
      if (e == null) return@collectLatest
      while (true) {
        val pcm = withContext(Dispatchers.IO) { runCatching { e.audio() }.getOrNull() } ?: return@collectLatest
        try {
          encoder.encode(pcm, app.live)
        } catch (c: CancellationException) {
          throw c
        } catch (t: Exception) {
          log.add("encoder failed (${t.message}), restarting it")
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
    val device = combine(app.engine.engine, app.antenna.changes(), live) { e, antenna, flowing ->
      Triple(e != null, antenna, flowing)
    }
    combine(device, radio.status, app.settings.radioWanted, app.audio.listeners, app.stations.all) { d, status, wanted, listeners, stations ->
      StreamState(
        running = true,
        engineConnected = d.first,
        antenna = d.second,
        live = d.third,
        radio = status,
        radioWanted = wanted,
        listeners = listeners,
        stations = stations,
      )
    }.collect { app.state.value = it }
  }

  companion object {
    /** AAC bitrate of the live stream (~58 MB per hour per listener). */
    const val BITRATE = 128_000
    private const val POLL_MS = 2_000L
    private const val ENCODER_RETRY_MS = 1_000L
    private const val LISTENS_SWEEP_MS = 10_000L
  }
}
