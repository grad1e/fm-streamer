package com.example.fmstreamer.radio

import com.example.fmstreamer.audio.LiveBuffer
import com.example.fmstreamer.data.EventLog
import com.example.fmstreamer.data.Settings
import com.example.fmstreamer.data.Stations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.log10
import kotlin.math.roundToInt

/** What the radio is doing right now, as reported by the engine. */
data class RadioStatus(
  val on: Boolean = false,
  val frequency: String? = null,
  /** Station name it broadcasts (RDS PS). */
  val ps: String = "",
  /** Now playing text it broadcasts (RDS RT). */
  val rt: String = "",
  /** Sound level of the capture (16-bit RMS); near zero means silence. */
  val rms: Double = 0.0,
  /** How strongly the station is received, in dBm (about -60 is strong, below about -90 is noise); null if unknown. */
  val signalDbm: Int? = null,
  /** False just after a tune, while [rms] still measures the old station. */
  val levelSettled: Boolean = true,
) {
  /** [rms] in decibels below full scale (0 is the loudest possible); null while off, just tuned, or with no sound at all. */
  val levelDb: Int? get() = if (on && levelSettled && rms >= 1) (20 * log10(rms / 32768)).roundToInt() else null
}

/** A station found by [RadioController.scan]; [signalDbm] as in [RadioStatus]. */
data class FoundStation(val f: String, val ps: String, val signalDbm: Int? = null)

/**
 * Turns the radio on and off, tunes and scans, through the [FmEngine]. Calls are serialised; all
 * are suspending and do the binder calls off the main thread.
 */
class RadioController(
  private val connection: EngineConnection,
  private val stations: Stations,
  private val settings: Settings,
  private val live: LiveBuffer,
  private val log: EventLog,
) {
  private val lock = Mutex()

  private val _status = MutableStateFlow(RadioStatus())
  val status: StateFlow<RadioStatus> = _status.asStateFlow()

  /** When the radio was last started, so the watchdog gives it time before judging it. */
  @Volatile var lastStartAt = 0L
    private set

  /** Frame where the audio of the last tuned station begins, for players that switch over. */
  @Volatile var lastTuneMark: Long? = null
    private set

  /** When the station last changed on a running radio, see [RadioStatus.levelSettled]. */
  private var tunedAt = 0L

  private val engine: IFmEngine? get() = connection.engine.value

  private fun currentKhz(): Int = Stations.toKhz(stations.current ?: stations.frequencies.firstOrNull() ?: DEFAULT_STATION)

  /** Powers the radio on at the current station (or [khz]). */
  suspend fun start(khz: Int = currentKhz()): Boolean = lock.withLock { startLocked(khz) }

  private suspend fun startLocked(khz: Int): Boolean {
    val e = engine ?: return false
    val ok = io { runCatching { e.start(khz) }.getOrDefault(false) }
    if (!ok) { log.add("engine could not start the radio"); return false }
    lastStartAt = System.currentTimeMillis()
    log.add("radio on at ${Stations.fromKhz(khz)}")
    refreshLocked()
    return true
  }

  suspend fun stop() = lock.withLock {
    engine?.let { e -> io { runCatching { e.stop() } } }
    live.clear()
    refreshLocked()
  }

  suspend fun restart(): Boolean = lock.withLock {
    val e = engine ?: return false
    io { runCatching { e.stop() } }
    live.clear()
    startLocked(currentKhz())
  }

  /** The user (web page or a listener connecting) wants the radio on. */
  suspend fun turnOn(reason: String): Boolean {
    settings.setRadioWanted(true)
    log.add("radio turned on ($reason)")
    return start()
  }

  /** The user, or idle-off, wants the radio off; it stays off until someone turns it on. */
  suspend fun turnOff(reason: String) {
    settings.setRadioWanted(false)
    stop()
    log.add("radio turned off ($reason)")
  }

  /**
   * Tunes to [freq], powering the radio on if needed. On success [lastTuneMark] tells players
   * where the new station's audio starts.
   */
  suspend fun tune(freq: String): Boolean = lock.withLock {
    val f = Stations.normalize(freq) ?: return false
    val khz = Stations.toKhz(f)
    val e = engine ?: return false
    if (!settings.radioWanted.value) settings.setRadioWanted(true) // picking a station means "I want to listen"
    val before = live.next
    val ok = if (!isOn(e)) startLocked(khz) else {
      io { runCatching { e.tune(khz) }.getOrDefault(false) }.also { tunedAt = System.currentTimeMillis() }
    }
    if (!ok) { log.add("could not tune to $f"); return false }
    stations.current = f
    // the new station's audio reaches the encoder a little after the tune
    lastTuneMark = maxOf(before, live.next) + TUNE_LATENCY_FRAMES
    delay(TUNE_WAIT_MS) // let some of the new station buffer, so a new player starts at once
    log.add("tuned to $f")
    refreshLocked()
    true
  }

  /** Next ([delta] = 1) or previous (-1) saved station. */
  suspend fun step(delta: Int): Boolean {
    val list = stations.frequencies.ifEmpty { return false }
    val i = list.indexOf(stations.current)
    return tune(if (i < 0) list.first() else list[(i + delta).mod(list.size)])
  }

  /** Stations the radio receives, strongest first (turns the radio on if needed); learns their broadcast names. */
  suspend fun scan(): List<FoundStation> {
    val e = engine ?: return emptyList()
    if (!isOn(e) && !turnOn("to scan for stations")) return emptyList()
    val found = lock.withLock { io { runCatching { JSONArray(e.scan()) }.getOrDefault(JSONArray()) } }
    log.add("scan found ${found.length()} stations")
    return (0 until found.length()).map { i ->
      val o = found.getJSONObject(i)
      val f = Stations.fromKhz(o.getInt("khz"))
      val ps = o.optString("ps")
      if (ps.isNotBlank()) stations.learnRds(f, ps)
      FoundStation(f, ps, o.dbm())
    }.sortedByDescending { it.signalDbm ?: Int.MIN_VALUE }
  }

  /** Stops the stock FM app, which would otherwise take the tuner and audio path. */
  suspend fun stopStockFmApp() {
    engine?.let { e -> io { runCatching { e.forceStop(STOCK_FM_PACKAGE) } } }
  }

  /** Reads the engine's state into [status] (and learns the station's broadcast name). */
  suspend fun refresh() = lock.withLock { refreshLocked() }

  private suspend fun refreshLocked() {
    val e = engine
    val st = e?.let { io { runCatching { JSONObject(it.status()) }.getOrNull() } }
    if (st == null) { _status.value = RadioStatus(frequency = stations.current); return }
    val on = st.optBoolean("on")
    val frequency = st.optInt("khz").takeIf { on && it > 0 }?.let(Stations::fromKhz) ?: stations.current
    val ps = st.optString("ps").trim()
    if (on && frequency != null && ps.isNotBlank()) stations.learnRds(frequency, ps)
    _status.value = RadioStatus(on, frequency, ps, st.optString("rt").trim(), st.optDouble("rms", 0.0), st.dbm().takeIf { on }, levelSettled = System.currentTimeMillis() - tunedAt >= LEVEL_SETTLE_MS)
  }

  private fun JSONObject.dbm(): Int? = optInt("signal").takeIf { it < 0 }

  private suspend fun isOn(e: IFmEngine): Boolean =
    io { runCatching { JSONObject(e.status()).optBoolean("on") }.getOrDefault(false) }

  private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

  companion object {
    const val STOCK_FM_PACKAGE = "com.android.fmradio"
    private const val DEFAULT_STATION = "93.5"
    /** Frames between a tune and the new station's audio reaching the encoder (~0.3 s). */
    private const val TUNE_LATENCY_FRAMES = 13
    /** The engine measures in 5 s windows, so the first one with only the new station ends within 10 s. */
    private const val LEVEL_SETTLE_MS = 10_000L
    /** Wait after a tune before answering, so the new station is already buffered. */
    private const val TUNE_WAIT_MS = 800L
  }
}
