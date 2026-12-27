package com.example.fmstreamer.radio

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.radio.ProgramSelector
import android.hardware.radio.RadioManager
import android.hardware.radio.RadioMetadata
import android.hardware.radio.RadioTuner
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.Method
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Drives the FM radio directly, without the stock FM app. Runs in a Shizuku user service as the
 * adb shell user, which (unlike normal apps) may use Android's broadcast-radio API and capture the
 * FM tuner's audio. Sequence found by watching the FM app: open a tuner session and tune; switch
 * on the Unisoc FM audio path; unmute; `fm_record=1`; then record from the FM tuner source.
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi")
class FmEngine() : IFmEngine.Stub() {

  /** Shizuku prefers this constructor; we use the system context like the adb test did. */
  @Suppress("UNUSED_PARAMETER")
  constructor(context: Context) : this()

  private val ctx: Context = systemContext()
  private val audioManager = ctx.getSystemService(AudioManager::class.java)
  private val callbacks = HandlerThread("fm-engine").apply { start() }
  private val lock = Any()

  private var tuner: RadioTuner? = null
  private var pathOn = false
  @Volatile private var khz = 0
  @Volatile private var ps = ""
  @Volatile private var rt = ""
  @Volatile private var capturing = false
  /** Records silence while [scan] visits other stations, so listeners don't hear bits of them. */
  @Volatile private var hushed = false
  /** Strength of the tuned station in dBm, kept by [watchSignal]; null until it is measured. */
  @Volatile private var signal: Int? = null
  /** Keeps [khz] and [signal] about the same station; never held during a radio call. */
  private val signalLock = Any()
  private var captureThread: Thread? = null
  @Volatile private var pcmOut: OutputStream? = null
  @Volatile private var bytes = 0L
  @Volatile private var rms = 0.0

  // ---- IFmEngine ------------------------------------------------------------

  override fun start(khz: Int): Boolean = synchronized(lock) {
    try {
      // watched from the moment it opens: a retry after a failure further down reuses this tuner
      val t = tuner ?: (openTuner() ?: return false).also { tuner = it; watchSignal(it) }
      val moved = khz != this.khz
      if (moved) { ps = ""; rt = "" }
      t.tune(ProgramSelector.createAmFmSelector(RadioManager.BAND_FM, khz))
      setStation(khz, moved)
      if (!pathOn) {
        setFmAudioPath(true)
        audioManager.setParameters("FM_mute=0")
        audioManager.setParameters("fm_record=1")
        pathOn = true
      }
      if (!capturing) startCapture()
      Log.i(TAG, "started at $khz")
      true
    } catch (e: Throwable) {
      Log.e(TAG, "start failed", e)
      false
    }
  }

  override fun stop(): Unit = synchronized(lock) {
    capturing = false
    captureThread?.join(2_000) // a restart must not leave two capture threads running
    captureThread = null
    rms = 0.0
    if (pathOn) {
      runCatching { audioManager.setParameters("fm_record=0") }
      runCatching { setFmAudioPath(false) }
      pathOn = false
    }
    runCatching { tuner?.close() }
    tuner = null
    signal = null
    Log.i(TAG, "stopped")
    Unit
  }

  override fun tune(khz: Int): Boolean = synchronized(lock) {
    val t = tuner ?: return false
    return try {
      ps = ""; rt = ""; signal = null
      t.tune(ProgramSelector.createAmFmSelector(RadioManager.BAND_FM, khz))
      setStation(khz, moved = true)
      true
    } catch (e: Throwable) {
      Log.e(TAG, "tune failed", e)
      false
    }
  }

  override fun status(): String = JSONObject()
    .put("on", tuner != null && capturing)
    .put("khz", khz)
    .put("ps", ps.trim())
    .put("rt", rt.trim())
    .put("bytes", bytes)
    .put("rms", rms)
    .putOpt("signal", signal)
    .toString()

  override fun audio(): ParcelFileDescriptor {
    val (read, write) = ParcelFileDescriptor.createPipe()
    val old = pcmOut
    pcmOut = ParcelFileDescriptor.AutoCloseOutputStream(write)
    runCatching { old?.close() }
    return read
  }

  override fun scan(): String {
    val t = synchronized(lock) { tuner } ?: return "[]"
    val found = sortedMapOf<Int, JSONObject>()
    val back = khz // the callback changes khz while the scan moves around
    hushed = true
    try {
      val list = checkNotNull(t.getDynamicProgramList(null)) { "no station list" }
      val done = CountDownLatch(1)
      list.addOnCompleteListener { done.countDown() }
      done.await(4, TimeUnit.SECONDS)
      for (info in list.toList()) {
        val k = runCatching { info.selector.primaryId.value.toInt() }.getOrNull() ?: continue
        if (k !in 87_500..108_000) continue
        found[k] = JSONObject()
          .put("khz", k)
          .put("ps", info.metadata?.getString(RadioMetadata.METADATA_KEY_RDS_PS)?.trim().orEmpty())
      }
      list.close()
      // the list gives every station the same strength, so visit each one and measure it
      // (not for too long: every other radio command waits until the scan ends)
      val until = System.currentTimeMillis() + SCAN_MEASURE_MS
      for ((k, station) in found) {
        if (System.currentTimeMillis() >= until) break
        t.tune(ProgramSelector.createAmFmSelector(RadioManager.BAND_FM, k))
        Thread.sleep(SIGNAL_SETTLE_MS)
        station.putOpt("signal", signalDbm(t) ?: if (System.currentTimeMillis() < until) signalDbm(t) else null)
      }
      t.tune(ProgramSelector.createAmFmSelector(RadioManager.BAND_FM, back))
      Thread.sleep(SIGNAL_SETTLE_MS) // so the callbacks of the visited stations are over
    } catch (e: Throwable) {
      Log.e(TAG, "scan failed", e)
    }
    Log.i(TAG, "scan found ${found.size} stations")
    // the HAL mutes the chip for its sweep and leaves it muted; a fresh session brings the sound back
    // (the audio pipe to the app stays open, so listeners only hear a short gap)
    synchronized(lock) { if (tuner === t) { stop(); start(back) } }
    hushed = false
    return JSONArray(found.values).toString()
  }

  override fun forceStop(pkg: String) {
    runCatching { Runtime.getRuntime().exec(arrayOf("am", "force-stop", pkg)).waitFor() }
  }

  override fun destroy() {
    stop()
    System.exit(0)
  }

  // ---- internals --------------------------------------------------------------

  /**
   * How strongly the tuned station is received, in dBm (about -60 is strong, below about -90 is
   * noise); null if the radio doesn't say. Unisoc's driver answers the vendor parameter "rssi" with
   * the number without its minus sign; the standard signalStrength is always 0 on it. Slow: about
   * half a second, and now and then it hangs for 4 s and fails, so [status] never waits for it.
   */
  private fun signalDbm(t: RadioTuner): Int? =
    runCatching { t.getParameters(listOf("rssi"))["rssi"]?.toInt() }.getOrNull()?.takeIf { it in 20..130 }?.let { -it }

  /** The tuner is now on [khz]; if that is another station, a reading of the old one no longer counts. */
  private fun setStation(khz: Int, moved: Boolean) = synchronized(signalLock) {
    this.khz = khz
    if (moved) signal = null
  }

  /** Keeps [signal] current while [t] is the open tuner: soon after a station change, then now and then. */
  private fun watchSignal(t: RadioTuner) {
    thread(name = "fm-signal", isDaemon = true) {
      var measured = 0
      var next = 0L
      var failures = 0
      while (tuner === t) {
        Thread.sleep(1_000)
        val k = khz
        if (hushed || (k == measured && System.currentTimeMillis() < next)) continue
        val dbm = signalDbm(t)
        failures = if (dbm == null) failures + 1 else 0
        synchronized(signalLock) {
          // drop the reading if the station changed meanwhile; one failure keeps the last value
          if (tuner === t && khz == k && (dbm != null || failures >= SIGNAL_FAILURES)) signal = dbm
        }
        measured = k
        next = System.currentTimeMillis() + if (dbm == null) 3_000 else SIGNAL_EVERY_MS
      }
    }
  }

  private fun openTuner(): RadioTuner? {
    val rm = RadioManager(ctx)
    val modules = ArrayList<RadioManager.ModuleProperties>()
    rm.listModules(modules)
    if (modules.isEmpty()) { Log.e(TAG, "no radio module"); return null }
    // HAL 2.0 only allows sessions with audio
    return rm.openTuner(modules[0].id, null, true, object : RadioTuner.Callback() {
      override fun onProgramInfoChanged(info: RadioManager.ProgramInfo) {
        runCatching {
          val k = info.selector.primaryId.value.toInt()
          if (k != khz) { ps = ""; rt = "" } // the name and song belong to the old station
          khz = k
        }
        info.metadata?.let { md ->
          md.getString(RadioMetadata.METADATA_KEY_RDS_PS)?.let { ps = it }
          md.getString(RadioMetadata.METADATA_KEY_RDS_RT)?.let { rt = it }
        }
      }

      override fun onError(status: Int) {
        Log.w(TAG, "tuner error $status")
      }

      override fun onControlChanged(control: Boolean) {
        Log.w(TAG, "tuner control: $control")
      }
    }, Handler(callbacks.looper)).also { Log.i(TAG, "tuner opened: $it") }
  }

  private val fmPath: Pair<Any, Method> by lazy {
    val cls = Class.forName("android.media.UnisocAudioManager")
    val uam = cls.getMethod("getInstance", Context::class.java).invoke(null, ctx)!!
    uam to cls.getMethod(
      "setDeviceConnectionStateForFM", Int::class.java, Int::class.java, String::class.java, String::class.java
    )
  }

  private fun setFmAudioPath(on: Boolean) {
    val (uam, m) = fmPath
    m.invoke(uam, AUDIO_DEVICE_OUT_FM, if (on) 1 else 0, "", "")
  }

  private fun startCapture() {
    val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
    @Suppress("DEPRECATION")
    val rec = AudioRecord(
      AUDIO_SOURCE_FM_TUNER, RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT,
      maxOf(min * 4, 65536)
    )
    check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord not initialized" }
    capturing = true
    rec.startRecording()
    captureThread = thread(name = "fm-capture") {
      val buf = ByteArray(4096)
      var sum = 0.0
      var n = 0L
      var windowStart = System.currentTimeMillis()
      try {
        while (capturing) {
          val r = rec.read(buf, 0, buf.size)
          if (r <= 0) { Log.w(TAG, "read $r"); Thread.sleep(50); continue }
          bytes += r
          if (hushed) buf.fill(0, 0, r)
          var i = 0
          while (i + 1 < r) {
            val s = ((buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
            sum += (s * s).toDouble(); n++
            i += 2
          }
          val now = System.currentTimeMillis()
          if (now - windowStart >= 5_000) {
            rms = sqrt(sum / maxOf(1, n))
            Log.i(TAG, "capture rms=${rms.toInt()} bytes=$bytes khz=$khz ps='${ps.trim()}'")
            sum = 0.0; n = 0; windowStart = now
          }
          val out = pcmOut
          if (out != null) {
            try {
              out.write(buf, 0, r)
            } catch (_: IOException) {
              if (pcmOut === out) pcmOut = null // reader went away
            }
          }
        }
      } finally {
        rec.stop()
        rec.release()
        Log.i(TAG, "capture ended")
      }
    }
  }

  companion object {
    const val TAG = "FmEngine"
    const val RATE = 44100
    /** Wait after a tune before measuring the new station. */
    private const val SIGNAL_SETTLE_MS = 150L
    /** Rare, because a station change has to wait while a reading runs. */
    private const val SIGNAL_EVERY_MS = 15_000L
    /** After this many failed readings in a row the last value is too old to show. */
    private const val SIGNAL_FAILURES = 3
    /** A scan starts no new measurement after this long; stations not reached get no signal. */
    private const val SCAN_MEASURE_MS = 4_000L
    /** MediaRecorder.AudioSource.RADIO_TUNER (hidden). */
    const val AUDIO_SOURCE_FM_TUNER = 1998
    /** AUDIO_DEVICE_OUT_FM. */
    const val AUDIO_DEVICE_OUT_FM = 0x100000

    private fun systemContext(): Context {
      val at = Class.forName("android.app.ActivityThread")
      val current = at.getMethod("currentActivityThread").invoke(null)
        ?: at.getMethod("systemMain").invoke(null)
      return at.getMethod("getSystemContext").invoke(current) as Context
    }
  }
}
