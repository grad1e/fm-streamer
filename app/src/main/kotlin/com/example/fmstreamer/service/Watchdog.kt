package com.example.fmstreamer.service

import com.example.fmstreamer.audio.LiveBuffer
import com.example.fmstreamer.data.EventLog
import com.example.fmstreamer.data.Settings
import com.example.fmstreamer.radio.EngineConnection
import com.example.fmstreamer.radio.RadioController
import com.example.fmstreamer.web.AudioStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Keeps the radio healthy: rebinds the engine if only it died, restarts the radio when its sound
 * stops or goes silent (e.g. the stock FM app took the tuner), and turns it off when nobody has
 * listened for a while (a listener connecting turns it back on).
 */
class Watchdog(
  private val connection: EngineConnection,
  private val radio: RadioController,
  private val audio: AudioStream,
  private val live: LiveBuffer,
  private val settings: Settings,
  private val log: EventLog,
) {
  private var lastListenerAt = System.currentTimeMillis()
  private var silentChecks = 0

  /** Runs until cancelled. */
  suspend fun run() {
    while (true) {
      delay(CHECK_MS)
      try {
        check()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log.add("watchdog check failed: $e") // keep watching
      }
    }
  }

  private suspend fun check() {
    if (connection.engine.value == null) {
      connection.bindIfNeeded()
      return
    }
    val now = System.currentTimeMillis()
    if (audio.listeners.value > 0) lastListenerAt = now
    radio.refresh()
    val st = radio.status.value
    // the capture keeps delivering buffers even when the tuner or audio path is gone, so check
    // the sound level, not just that frames arrive
    silentChecks = if (st.on && st.rms < SILENT_RMS) silentChecks + 1 else 0
    val flowing = now - live.lastFrameAt < LIVE_MS && silentChecks < 2
    when {
      !settings.radioWanted.value -> lastListenerAt = now // the idle clock starts when it's back on
      now - lastListenerAt > IDLE_MS -> {
        log.add("nobody listening for ${IDLE_MS / 60_000} min")
        radio.turnOff("nobody was listening")
      }
      now - radio.lastStartAt < CHECK_MS -> Unit // just started: give it a cycle
      !flowing -> {
        log.add(if (silentChecks >= 2) "audio silent, restarting" else "audio stopped, restarting")
        silentChecks = 0
        radio.stopStockFmApp()
        radio.restart()
      }
    }
  }

  companion object {
    const val CHECK_MS = 20_000L
    /** Audio counts as flowing if a frame arrived this recently. */
    const val LIVE_MS = 5_000L
    /** Turn the radio off after this long with nobody connected. */
    const val IDLE_MS = 5 * 60_000L
    /** Below this level (16-bit RMS) the capture is treated as silent (no radio). */
    const val SILENT_RMS = 30.0
  }
}
