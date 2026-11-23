package com.example.fmstreamer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.NetworkInterface
import kotlin.concurrent.thread

/**
 * Foreground service: runs the FM radio through [FmEngine] (in a Shizuku process), encodes its
 * live audio to AAC and serves it, with the listening page and its API, over HTTP.
 */
class StreamService : Service() {

  private var server: HttpServer? = null
  private lateinit var stations: Stations
  private val live = Broadcaster()
  private var encoder: AacEncoder? = null
  private val radioLock = Any()
  @Volatile private var running = false
  @Volatile private var liveMark: Long? = null
  @Volatile private var lastStartAt = 0L
  @Volatile private var lastListenerAt = System.currentTimeMillis()
  private var silentChecks = 0

  private val engine: IFmEngine? get() = DirectRadio.engine

  // held only while the radio is on, so the screen can be off without the CPU or Wi-Fi sleeping
  private val cpuLock by lazy {
    getSystemService(PowerManager::class.java)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fmstreamer:radio").apply { setReferenceCounted(false) }
  }
  @Suppress("DEPRECATION")
  private val wifiLock by lazy {
    getSystemService(WifiManager::class.java)
      .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fmstreamer:radio").apply { setReferenceCounted(false) }
  }

  private fun holdLocks(on: Boolean) {
    runCatching {
      if (on) { cpuLock.acquire(); wifiLock.acquire() } else { cpuLock.release(); wifiLock.release() }
    }.onFailure { Log.w(TAG, "locks", it) }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    stations = Stations(this)
    startInForeground()
    running = true
    isRunning = true
    current = this
    server = HttpServer(port(this), ::handleApi, live, ::onListen, ::onLeave).also {
      runCatching { it.start() }.onFailure { e -> Log.e(TAG, "server failed", e); log("server failed: ${e.message}") }
    }
    antenna = earphonesConnected(this)
    getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceCallback, null)
    if (!antenna) log("earphones (antenna) unplugged")
    DirectRadio.onEngine = { connected -> thread(isDaemon = true) { onEngineChanged(connected) } }
    Shizuku.addBinderReceivedListenerSticky(shizukuUp)
    Shizuku.addBinderDeadListener(shizukuDown)
    Shizuku.addRequestPermissionResultListener(shizukuAllowed)
    if (engine != null) thread(isDaemon = true) { onEngineChanged(true) } // already bound (e.g. port change)
    thread(name = "watchdog", isDaemon = true) { watchdog() }
    log("service started")
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      log("stopped from notification")
      stopAll(this)
      return START_NOT_STICKY
    }
    return START_STICKY
  }

  override fun onDestroy() {
    running = false
    isRunning = false
    if (current === this) current = null
    listenerCount = 0
    Shizuku.removeBinderReceivedListener(shizukuUp)
    Shizuku.removeBinderDeadListener(shizukuDown)
    Shizuku.removeRequestPermissionResultListener(shizukuAllowed)
    DirectRadio.onEngine = null
    encoder?.stop()
    holdLocks(false)
    engine?.let { e -> thread(isDaemon = true) { runCatching { e.stop() } } }
    DirectRadio.unbind(this)
    getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
    server?.stop()
    log("service stopped")
    super.onDestroy()
  }

  // ---- Shizuku / engine -------------------------------------------------------

  private val shizukuUp = Shizuku.OnBinderReceivedListener {
    if (running && engine == null && DirectRadio.bind(this)) Log.i(TAG, "Shizuku available, binding engine")
  }

  private val shizukuAllowed = Shizuku.OnRequestPermissionResultListener { _, result ->
    if (result == PackageManager.PERMISSION_GRANTED && running && engine == null) DirectRadio.bind(this)
  }

  private val shizukuDown = Shizuku.OnBinderDeadListener {
    thread(isDaemon = true) { onEngineChanged(false) }
  }

  /** Both a binder death and a disconnect report the same loss; act once. */
  @Volatile private var connected = false

  private fun onEngineChanged(isUp: Boolean) = synchronized(radioLock) {
    if (!running || isUp == connected) return
    connected = isUp
    if (isUp) {
      log("Shizuku engine connected")
      // the stock FM app must let go of the tuner and audio path
      runCatching { engine?.forceStop(FM_PKG) }
      if (radioWanted(this)) startRadio()
    } else {
      log("Shizuku stopped: no radio until it's started again")
      encoder?.stop()
      encoder = null
      live.clear()
      holdLocks(false)
    }
    updateNotification()
  }

  // ---- earphones (the FM antenna) ---------------------------------------------

  /** Wired earphones in the 3.5 mm jack: they're the FM antenna. */
  @Volatile private var antenna = true

  private val deviceCallback = object : AudioDeviceCallback() {
    override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onDevicesChanged()
    override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onDevicesChanged()
  }

  private fun onDevicesChanged() {
    val now = earphonesConnected(this)
    if (now == antenna) return
    antenna = now
    updateNotification()
    log(if (now) "earphones plugged back in" else "earphones (antenna) unplugged: only static until they're back")
  }

  // ---- radio ------------------------------------------------------------------

  private fun currentKhz(): Int = Stations.toKhz(stations.current ?: stations.list().firstOrNull() ?: "93.5")

  /** Powers the radio on through the engine and starts encoding its audio. */
  private fun startRadio(khz: Int = currentKhz()): Boolean = synchronized(radioLock) {
    val e = engine ?: return false
    return try {
      if (!e.start(khz)) { log("engine could not start the radio"); return false }
      if (encoder == null) encoder = AacEncoder(live, BITRATE).also { it.start(e.audio()) }
      holdLocks(true)
      lastStartAt = System.currentTimeMillis()
      log("radio on at ${Stations.fromKhz(khz)}")
      true
    } catch (t: Throwable) {
      log("engine failed: ${t.message}")
      false
    }
  }

  private fun stopRadio() = synchronized(radioLock) {
    encoder?.stop()
    encoder = null
    runCatching { engine?.stop() }
    live.clear()
    holdLocks(false)
  }

  private fun isOn(): Boolean =
    runCatching { JSONObject(engine!!.status()).optBoolean("on") }.getOrDefault(false)

  private fun radioOn(reason: String): Boolean {
    setRadioWanted(this, true)
    log("radio turned on ($reason)")
    return startRadio()
  }

  private fun radioOff(reason: String): Boolean {
    setRadioWanted(this, false)
    stopRadio()
    log("radio turned off ($reason)")
    return true
  }

  /** Someone connected to the stream: if the radio was switched off, turn it back on. */
  private fun onListen() {
    lastListenerAt = System.currentTimeMillis()
    listenersChanged()
    if (radioWanted(this)) return
    setRadioWanted(this, true) // right away, so a second listener doesn't start it twice
    log("radio turned on (a listener connected)")
    thread(name = "radio-on") { startRadio() }
  }

  private fun onLeave() {
    lastListenerAt = System.currentTimeMillis()
    listenersChanged()
  }

  private fun listenersChanged() {
    if (!running) return // a player disconnecting after Stop mustn't bring the notification back
    listenerCount = server?.listeners?.get() ?: 0
    updateNotification()
  }

  private fun tune(freq: String): Boolean {
    val f = Stations.normalize(freq) ?: return false
    val khz = Stations.toKhz(f)
    val e = engine ?: return false
    if (!radioWanted(this)) setRadioWanted(this, true) // picking a station means "I want to listen"
    val before = live.next
    val ok = if (encoder == null || !isOn()) startRadio(khz) else runCatching { e.tune(khz) }.getOrDefault(false)
    if (!ok) { log("could not tune to $f"); return false }
    stations.current = f
    // the new station's audio reaches the encoder a little after the tune
    liveMark = maxOf(before, live.next) + TUNE_LATENCY_FRAMES
    Thread.sleep(TUNE_WAIT_MS) // let some of the new station buffer, so a new player starts at once
    log("tuned to $f")
    return true
  }

  private fun step(delta: Int): Boolean {
    val list = stations.list().ifEmpty { return false }
    val i = list.indexOf(stations.current)
    return tune(if (i < 0) list.first() else list[(i + delta).mod(list.size)])
  }

  /** Stations the radio receives (frequency to RDS name), for the app's station editor. */
  private fun scan(): List<Pair<String, String>> {
    val e = engine ?: return emptyList()
    if (!isOn() && !radioOn("to scan for stations")) return emptyList()
    val found = runCatching { JSONArray(e.scan()) }.getOrDefault(JSONArray())
    log("scan found ${found.length()} stations")
    return (0 until found.length()).map { i ->
      val o = found.getJSONObject(i)
      val f = Stations.fromKhz(o.getInt("khz"))
      val ps = o.optString("ps")
      if (ps.isNotBlank()) stations.learnRds(f, ps)
      f to ps
    }
  }

  // ---- watchdog -----------------------------------------------------------------

  private fun watchdog() {
    while (running) {
      Thread.sleep(CHECK_MS)
      if (!running) break
      if (engine == null) {
        if (DirectRadio.shizukuReady()) DirectRadio.bind(this) // e.g. only the engine process died
        continue
      }
      if ((server?.listeners?.get() ?: 0) > 0) lastListenerAt = System.currentTimeMillis()
      val st = runCatching { JSONObject(engine!!.status()) }.getOrNull()
      // the capture keeps delivering buffers even if the tuner or audio path is gone (e.g. the stock
      // FM app took the radio), so check the sound level, not just that frames arrive
      silentChecks = if (st?.optBoolean("on") == true && st.optDouble("rms", 0.0) < SILENT_RMS) silentChecks + 1 else 0
      val flowing = System.currentTimeMillis() - live.lastFrameAt < 5_000 && silentChecks < 2
      when {
        !radioWanted(this) -> lastListenerAt = System.currentTimeMillis() // idle clock starts when it's back on
        System.currentTimeMillis() - lastListenerAt > IDLE_MS -> {
          log("nobody listening for ${IDLE_MS / 60_000} min")
          radioOff("nobody was listening")
        }
        System.currentTimeMillis() - lastStartAt < CHECK_MS -> Unit // just started: give it a cycle
        !flowing -> {
          log(if (silentChecks >= 2) "audio silent, restarting" else "audio stopped, restarting")
          silentChecks = 0
          runCatching { engine?.forceStop(FM_PKG) }
          stopRadio()
          startRadio()
        }
      }
    }
  }

  // ---- HTTP API -------------------------------------------------------------------

  private fun handleApi(method: String, path: String, query: Map<String, String>): String? = when {
    path == "/status" -> statusJson()
    method != "POST" -> null
    path == "/tune" -> query["f"]?.let { changeResult(tune(it)) } ?: """{"ok":false,"error":"missing f"}"""
    path == "/next" -> changeResult(step(+1))
    path == "/prev" -> changeResult(step(-1))
    path == "/restart" -> ok(engine != null && run { stopRadio(); startRadio() })
    path == "/radio/on" -> ok(radioOn("from the web page"))
    path == "/radio/off" -> {
      // the caller has just disconnected its player; give the server a moment to notice
      val l = server?.listeners
      val end = System.currentTimeMillis() + 3_000
      while ((l?.get() ?: 0) > 0 && System.currentTimeMillis() < end) Thread.sleep(200)
      val others = l?.get() ?: 0
      if (others > 0) """{"ok":false,"others":$others}""" else ok(radioOff("from the web page"))
    }
    else -> null
  }

  private fun ok(b: Boolean) = """{"ok":$b}"""

  private fun changeResult(ok: Boolean): String =
    if (ok && liveMark != null) """{"ok":true,"mark":$liveMark}""" else ok(ok)

  private fun statusJson(): String {
    val st = engine?.let { e -> runCatching { JSONObject(e.status()) }.getOrNull() }
    val on = st?.optBoolean("on") == true
    val current = st?.optInt("khz")?.takeIf { on && it > 0 }?.let(Stations::fromKhz) ?: stations.current
    val ps = st?.optString("ps").orEmpty()
    // learn station names from what they broadcast (RDS)
    if (on && current != null && ps.isNotBlank()) stations.learnRds(current, ps)
    return JSONObject().apply {
      put("ok", engine != null) // false: Shizuku isn't running
      put("busy", JSONObject.NULL)
      put("live", System.currentTimeMillis() - live.lastFrameAt < 5_000)
      put("radioOn", on)
      put("radioWanted", radioWanted(this@StreamService))
      put("antenna", antenna)
      put("listeners", server?.listeners?.get() ?: 0)
      put("frequency", current ?: JSONObject.NULL)
      put("station", current?.let(stations::name) ?: JSONObject.NULL)
      put("song", st?.optString("rt")?.trim()?.ifEmpty { null }?.takeIf { on } ?: JSONObject.NULL)
      put("stations", JSONArray().apply {
        stations.all().forEach { s -> put(JSONObject().put("f", s.f).put("name", s.name ?: JSONObject.NULL)) }
      })
    }.toString()
  }

  // ---- notification & log ---------------------------------------------------

  private fun startInForeground() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL, "Streaming", NotificationManager.IMPORTANCE_LOW))
    ServiceCompat.startForeground(this, 1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
  }

  private fun updateNotification() =
    getSystemService(NotificationManager::class.java).notify(1, buildNotification())

  private fun buildNotification(): Notification {
    val open = PendingIntent.getActivity(
      this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )
    val (title, text) = when {
      engine == null -> "Shizuku isn't running" to "Open Shizuku and start it to turn the radio on."
      !antenna -> "Earphones unplugged: plug them back in" to "The FM radio needs wired earphones as its antenna."
      else -> "FM Streamer · ${listenersText(listenerCount)}" to addresses().joinToString("  ") { "http://$it:${port(this)}" }
    }
    return Notification.Builder(this, CHANNEL)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle(title)
      .setContentText(text)
      .setContentIntent(open)
      .addAction(
        Notification.Action.Builder(
          null, "Stop streaming",
          PendingIntent.getService(
            this, 1, Intent(this, StreamService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
          ),
        ).build()
      )
      .setOngoing(true)
      .build()
  }

  private fun log(msg: String) {
    Log.i(TAG, msg)
    logFile(this).appendText("${java.time.LocalDateTime.now().withNano(0)} $msg\n")
    if (logFile(this).length() > 200_000) {
      val tail = logFile(this).readLines().takeLast(500)
      logFile(this).writeText(tail.joinToString("\n", postfix = "\n"))
    }
  }

  companion object {
    const val TAG = "FmStream"
    const val FM_PKG = "com.android.fmradio"
    const val DEFAULT_PORT = 8000
    const val CHANNEL = "stream"
    const val CHECK_MS = 20_000L
    /** Turn the radio off after this long with nobody connected; it comes back on when someone connects. */
    const val IDLE_MS = 5 * 60_000L
    /** AAC bitrate of the live stream (~58 MB per hour). */
    const val BITRATE = 128_000
    /** Frames between a tune and the new station's audio reaching the encoder (~0.3 s). */
    const val TUNE_LATENCY_FRAMES = 13
    /** Wait after a tune before answering, so the new station is already buffered. */
    const val TUNE_WAIT_MS = 800L
    /** Below this level (16-bit RMS) the capture is treated as silent (no radio). */
    const val SILENT_RMS = 30.0
    const val ACTION_STOP = "me.daryl.fmstreamer.STOP"

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun port(c: Context): Int = prefs(c).getInt("port", DEFAULT_PORT)

    /** Saves the port and restarts the service so the server listens on it. */
    fun setPort(c: Context, port: Int) {
      prefs(c).edit().putInt("port", port).commit()
      c.stopService(Intent(c, StreamService::class.java))
      start(c)
    }

    fun logFile(c: Context) = File(c.filesDir, "watchdog.log")

    /** True when wired (3.5 mm) earphones are plugged in: the FM antenna. */
    fun earphonesConnected(c: Context): Boolean =
      c.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
      }

    /** Players connected to /stream right now (for the app screen and notification). */
    @Volatile
    var listenerCount = 0
      private set

    fun listenersText(n: Int) = when (n) {
      0 -> "nobody listening"
      1 -> "1 listening"
      else -> "$n listening"
    }

    @Volatile
    private var current: StreamService? = null

    /** The same status the web page shows (station, song…), for the app screen; null when stopped. */
    fun status(): JSONObject? = current?.let { s -> runCatching { JSONObject(s.statusJson()) }.getOrNull() }

    /** Scans for stations (frequency to RDS name); empty if the radio can't run. Blocking. */
    fun scan(): List<Pair<String, String>> = current?.scan().orEmpty()

    /** True while the service is running (for the app screen). */
    @Volatile
    var isRunning = false
      private set

    /** Whether streaming should be on; Stop turns it off so a reboot doesn't restart it. */
    fun isEnabled(c: Context) = prefs(c).getBoolean("enabled", true)

    /** False after the web page's Stop (or idle) turned the radio off. */
    fun radioWanted(c: Context) = prefs(c).getBoolean("radioWanted", true)
    fun setRadioWanted(c: Context, on: Boolean) = prefs(c).edit().putBoolean("radioWanted", on).apply()

    fun start(c: Context) {
      prefs(c).edit().putBoolean("enabled", true).putBoolean("radioWanted", true).apply()
      c.startForegroundService(Intent(c, StreamService::class.java))
    }

    /** Stops everything: the radio, the stream server and the watchdog. */
    fun stopAll(c: Context) {
      prefs(c).edit().putBoolean("enabled", false).apply()
      DirectRadio.engine?.let { e -> thread(isDaemon = true) { runCatching { e.stop() } } }
      c.stopService(Intent(c, StreamService::class.java))
      logFile(c).appendText("${java.time.LocalDateTime.now().withNano(0)} stopped: radio off\n")
    }

    /** IPv4 addresses (Wi-Fi, Tailscale) to show the user. */
    fun addresses(): List<String> = runCatching {
      NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is java.net.Inet4Address }
        .map { it.hostAddress!! }
    }.getOrDefault(emptyList())
  }
}
