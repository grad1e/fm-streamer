package com.example.fmstreamer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import org.json.JSONArray
import rikka.shizuku.Shizuku
import org.json.JSONObject
import java.io.File
import java.net.NetworkInterface
import kotlin.concurrent.thread

/**
 * Foreground service: serves the FM radio over HTTP, in one of two modes.
 *
 * Direct mode (when Shizuku is running): [FmEngine] drives the radio itself and our app encodes its
 * live audio to AAC. Station changes are instant and the FM app isn't used.
 *
 * FM-app mode (fallback, e.g. after a reboot before Shizuku is started): keeps the stock FM app
 * recording via accessibility and streams the growing recording (restarts it if it stops, rotates
 * files hourly, deletes only its own old files).
 */
class StreamService : Service() {

  private lateinit var recordings: Recordings
  private var server: HttpServer? = null
  @Volatile private var running = false
  @Volatile private var growing = false
  @Volatile private var busy: String? = null // what the FM app is being made to do right now
  @Volatile private var nextStationRefresh = 0L
  @Volatile private var lastRestartAt = 0L
  @Volatile private var lastListenerAt = System.currentTimeMillis()
  @Volatile private var lastMark: StreamMark? = null
  private var warnedNoAccess = false
  private val fmLock = Any()

  // direct mode
  private val live = Broadcaster()
  private var encoder: AacEncoder? = null
  @Volatile private var liveMark: Long? = null
  @Volatile private var engineStatus: JSONObject? = null
  private val directLock = Any()
  /** Which mode we last switched to (both a binder death and a disconnect report the same loss). */
  @Volatile private var inDirect = false
  private var silentChecks = 0

  /** True while the direct FM engine is connected (Shizuku running and permitted). */
  private val direct: Boolean get() = DirectRadio.engine != null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    recordings = Recordings(this)
    startInForeground()
    running = true
    isRunning = true
    current = this
    server = HttpServer(
      port(this), recordings, ::handleApi, ::markFor, ::onListen, ::onLeave, live = { if (direct) live else null },
    ).also {
      runCatching { it.start() }.onFailure { e -> Log.e(TAG, "server failed", e); log("server failed: ${e.message}") }
    }
    antenna = earphonesConnected(this)
    getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceCallback, null)
    if (!antenna) { log("earphones (antenna) unplugged"); updateNotification() }
    thread(name = "watchdog", isDaemon = true) { watchdog() }
    DirectRadio.onEngine = { connected -> thread(isDaemon = true) { onEngineChanged(connected) } }
    Shizuku.addBinderReceivedListenerSticky(shizukuUp)
    Shizuku.addBinderDeadListener(shizukuDown)
    Shizuku.addRequestPermissionResultListener(shizukuAllowed)
    FmControlService.onUserPower = { on ->
      // someone used the FM app's power button: treat it like the web page's Play/Stop
      if (!direct && on != radioWanted(this)) {
        setRadioWanted(this, on)
        log("radio turned ${if (on) "on" else "off"} on the phone")
        if (on) thread(isDaemon = true) { restartRecording() } else growing = false
      }
    }
    FmControlService.onStationListClosed = {
      // someone may have edited the FM app's station list: re-read it
      if (!direct) thread(isDaemon = true) {
        Thread.sleep(1_500)
        log("station list edited on the phone, refreshing")
        refreshStations()
        nextStationRefresh = System.currentTimeMillis() + STATIONS_MS
      }
    }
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
    FmControlService.onStationListClosed = null
    FmControlService.onUserPower = null
    Shizuku.removeBinderReceivedListener(shizukuUp)
    Shizuku.removeBinderDeadListener(shizukuDown)
    Shizuku.removeRequestPermissionResultListener(shizukuAllowed)
    DirectRadio.onEngine = null
    encoder?.stop()
    DirectRadio.engine?.let { e -> thread(isDaemon = true) { runCatching { e.stop() } } }
    DirectRadio.unbind(this)
    getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
    server?.stop()
    log("service stopped")
    super.onDestroy()
  }

  // ---- earphones (the FM antenna) ---------------------------------------------

  /** Wired earphones in the 3.5 mm jack: the FM app won't play without them (they're the antenna). */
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
    if (!now) {
      log("earphones (antenna) unplugged: radio can't play until they're back")
      growing = false
      return
    }
    log("earphones plugged back in")
    if (running && radioWanted(this) && !direct) thread(isDaemon = true) {
      Thread.sleep(2_000) // let the FM app notice the antenna
      restartRecording()
    }
  }

  // ---- watchdog -------------------------------------------------------------

  private fun watchdog() {
    Thread.sleep(5_000) // let things settle after boot
    var last = recordings.newest()?.length() ?: -1L
    var nextCleanup = 0L
    while (running) {
      Thread.sleep(CHECK_MS)
      if (!running) break
      if (direct) { directCheck(); continue }
      if (DirectRadio.shizukuReady()) DirectRadio.bind(this) // e.g. only the engine process died
      val f = recordings.newest()
      val size = f?.length() ?: -1L
      growing = size > last
      rememberState()
      if ((server?.listeners?.get() ?: 0) > 0) lastListenerAt = System.currentTimeMillis()
      when {
        !radioWanted(this) -> lastListenerAt = System.currentTimeMillis() // off: idle clock starts when it's back on
        !antenna -> Unit // earphones unplugged: retrying can't work; replugging restarts it
        System.currentTimeMillis() - lastListenerAt > IDLE_MS -> {
          log("nobody listening for ${IDLE_MS / 60_000} min")
          radioOff("nobody was listening")
        }
        System.currentTimeMillis() - lastRestartAt < CHECK_MS -> Unit // just (re)started: give it a cycle
        !growing -> {
          log("recording not growing (${f?.name}), recovering")
          restartRecording()
        }
        f != null && (recordings.startedAt(f) ?: Long.MAX_VALUE) < System.currentTimeMillis() - ROTATE_MS -> {
          log("rotating ${f.name}")
          restartRecording()
          nextCleanup = 0L
        }
      }
      last = recordings.newest()?.length() ?: -1L
      if (recordings.newest() == null && !warnedNoAccess) {
        warnedNoAccess = true
        log("can't see any recordings: grant Music and audio (or All files access)")
      }
      if (System.currentTimeMillis() >= nextCleanup) {
        cleanup()
        nextCleanup = System.currentTimeMillis() + 10 * 60_000L
      }
      if (stationsCache().isEmpty() || System.currentTimeMillis() >= nextStationRefresh) {
        refreshStations()
        nextStationRefresh = System.currentTimeMillis() + STATIONS_MS
      }
    }
  }

  private fun cleanup() = synchronized(fmLock) {
    val old = recordings.oldOwn(KEEP)
    if (old.isEmpty()) return
    busy = "cleaning up"
    try {
      wakeScreen()
      val deleted = recordings.delete(old)
      deleted.forEach { log("deleted ${it.name}") }
      if (deleted.size < old.size) log("could not delete ${(old - deleted.toSet()).map { it.name }}")
    } finally {
      busy = null
      FmControlService.instance?.bringToFront()
    }
  }

  private fun restartRecording(): Boolean = synchronized(fmLock) {
    val fm = FmControlService.instance ?: run { log("accessibility service off, can't control FM app"); return false }
    if (!antenna) return false // the FM app won't play without its earphone antenna
    busy = "starting recording"
    try {
      wakeScreen()
      if (!fm.bringToFront()) return false
      if (!fm.state().playing) {
        log("radio off, turning on")
        fm.click("play_button")
        Thread.sleep(4_000)
      }
      if (fm.state().recording) {
        fm.click("button_record")
        Thread.sleep(2_000)
      }
      val before = recordings.newest()
      fm.click("button_record")
      Thread.sleep(3_000)
      val now = recordings.newest()
      if (now != null && now != before) {
        recordings.markOwn(now)
        growing = true
        lastRestartAt = System.currentTimeMillis()
        log("recording started: ${now.name}")
        return true
      }
      log("recording did not start")
      return false
    } finally {
      busy = null
    }
  }

  @Suppress("DEPRECATION")
  private fun wakeScreen() {
    val pm = getSystemService(PowerManager::class.java)
    if (pm.isInteractive) return
    pm.newWakeLock(
      PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "fmstreamer:wake"
    ).acquire(10_000)
    Thread.sleep(1_000)
  }

  // ---- stations ---------------------------------------------------------------

  private val stationPrefs by lazy { getSharedPreferences("stations", MODE_PRIVATE) }

  private fun stationsCache(): List<String> =
    stationPrefs.getString("list", null)?.split(",")?.filter { it.isNotBlank() }.orEmpty()

  private fun names(): JSONObject = JSONObject(stationPrefs.getString("names", "{}")!!)

  @Volatile private var lastState: FmControlService.FmState? = null

  /** Reads the FM screen; learns station names (RDS) and remembers the current frequency. */
  private fun rememberState(): FmControlService.FmState? {
    val st = FmControlService.instance?.let { runCatching { it.state() }.getOrNull() } ?: return lastState
    if (st.frequency == null) return lastState
    if (st.station != null) {
      val n = names()
      if (n.optString(st.frequency) != st.station) {
        n.put(st.frequency, st.station)
        stationPrefs.edit().putString("names", n.toString()).apply()
      }
    }
    lastState = st
    stationPrefs.edit().putString("current", st.frequency).apply()
    return st
  }

  private fun refreshStations(): Boolean = synchronized(fmLock) {
    val fm = FmControlService.instance ?: return false
    busy = "reading stations"
    try {
      wakeScreen()
      val list = fm.readStations()
      if (list.isNotEmpty() && list != stationsCache()) {
        stationPrefs.edit().putString("list", list.joinToString(",")).apply()
        log("stations: ${list.joinToString()}")
      }
      return list.isNotEmpty()
    } finally {
      busy = null
    }
  }

  /** Radio off from the web page: stop recording, press the FM app's power button. */
  private fun radioOff(reason: String = "from the web page"): Boolean = synchronized(fmLock) {
    if (direct) {
      setRadioWanted(this, false)
      stopDirect()
      log("radio turned off ($reason)")
      return true
    }
    val fm = FmControlService.instance ?: return false
    setRadioWanted(this, false)
    busy = "turning the radio off"
    try {
      wakeScreen()
      if (!fm.bringToFront()) return false
      if (fm.state().recording) { fm.click("button_record"); Thread.sleep(2_000) }
      if (fm.state().playing) { fm.click("play_button"); Thread.sleep(1_500) }
      growing = false
      log("radio turned off ($reason)")
      return !fm.state().playing
    } finally {
      busy = null
    }
  }

  /** Someone connected to the stream: if the radio was switched off, turn it back on. */
  private fun onListen() {
    lastListenerAt = System.currentTimeMillis()
    listenersChanged()
    if (radioWanted(this)) return
    setRadioWanted(this, true) // right away, so a second listener doesn't start it twice
    log("radio turned on (a listener connected)")
    thread(name = "radio-on") { ensureOn() }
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

  /** Radio on: power on (if needed) and start recording so the stream has sound. */
  private fun radioOn(): Boolean {
    setRadioWanted(this, true)
    log("radio turned on from the web page")
    return ensureOn()
  }

  /** Gets sound flowing: the direct engine, or the FM app's recording. */
  private fun ensureOn(): Boolean = if (direct) startDirect() else restartRecording()

  private fun tune(freq: String): Boolean {
    if (direct) return tuneDirect(freq)
    val fm = FmControlService.instance ?: return false
    val wasOff = !radioWanted(this)
    if (wasOff) setRadioWanted(this, true) // picking a station means "I want to listen"
    // the FM app's station list doesn't work while its power is off: turn it on first
    if (!fm.state().playing) restartRecording()
    val ok = synchronized(fmLock) {
      busy = "changing to $freq"
      try {
        wakeScreen()
        fm.tune(freq)
      } finally {
        busy = null
      }
    }
    log(if (ok) "tuned to $freq" else "could not tune to $freq")
    rememberState()
    // the FM app keeps recording across station changes; restart it if it didn't
    if ((ok || wasOff) && !fm.state().recording) restartRecording()
    if (ok) markStationChange()
    return ok
  }

  /**
   * Remembers where in the recording the new station starts, so a listener can reconnect from
   * exactly there and hear the new station first (not the last seconds of the old one).
   */
  private fun markStationChange() {
    Thread.sleep(MARK_DELAY_MS) // audio from before the change may still be in the encoder
    val f = recordings.newest() ?: return
    lastMark = StreamMark(System.currentTimeMillis(), f, f.length())
  }

  /** Where the latest station change starts in the recording, if [id] matches it. */
  fun markFor(id: Long): StreamMark? = lastMark?.takeIf { it.id == id }

  private fun changeResult(ok: Boolean): String {
    val mark = if (direct) liveMark else lastMark?.id
    return if (ok && mark != null) """{"ok":true,"mark":$mark}""" else ok(ok)
  }

  private fun step(delta: Int): Boolean {
    val list = stationsCache().ifEmpty { if (refreshStations()) stationsCache() else return false }
    val cur = (if (direct) null else rememberState()?.frequency) ?: stationPrefs.getString("current", null)
    val i = list.indexOf(cur)
    val next = if (i < 0) list.first() else list[(i + delta).mod(list.size)]
    return tune(next)
  }

  // ---- direct mode (Shizuku engine) -------------------------------------------

  private val shizukuUp = Shizuku.OnBinderReceivedListener {
    if (running && !direct && DirectRadio.bind(this)) Log.i(TAG, "Shizuku available, binding engine")
  }

  private val shizukuAllowed = Shizuku.OnRequestPermissionResultListener { _, result ->
    if (result == android.content.pm.PackageManager.PERMISSION_GRANTED && running && !direct) DirectRadio.bind(this)
  }

  private val shizukuDown = Shizuku.OnBinderDeadListener {
    thread(isDaemon = true) { onEngineChanged(false) }
  }

  /** Engine connected: take over from the FM app. Engine lost: hand back to the FM app. */
  private fun onEngineChanged(connected: Boolean) = synchronized(fmLock) {
    if (!running || connected == inDirect) return
    inDirect = connected
    if (connected) {
      log("direct mode: Shizuku engine connected")
      // the FM app must let go of the tuner and audio path
      runCatching { DirectRadio.engine?.forceStop(FmControlService.FM_PKG) }
      updateNotification()
      if (radioWanted(this)) startDirect()
    } else {
      log("direct mode lost (Shizuku stopped): back to the FM app")
      encoder?.stop()
      encoder = null
      engineStatus = null
      updateNotification()
      val station = stationPrefs.getString("current", null)
      if (radioWanted(this) && antenna) thread(isDaemon = true) {
        restartRecording()
        // the FM app comes back on its own last station; put it on the one we were playing
        if (station != null && rememberState()?.frequency != station) tune(station)
      }
    }
  }

  private fun currentKhz(): Int {
    val f = stationPrefs.getString("current", null) ?: stationsCache().firstOrNull() ?: "93.5"
    return (f.toDouble() * 1000).toInt()
  }

  /** Powers the radio on through the engine and starts encoding its audio. */
  private fun startDirect(khz: Int = currentKhz()): Boolean = synchronized(directLock) {
    val e = DirectRadio.engine ?: return false
    return try {
      if (!e.start(khz)) { log("engine could not start the radio"); return false }
      if (encoder == null) {
        encoder = AacEncoder(live, BITRATE).also { it.start(e.audio()) }
      }
      lastRestartAt = System.currentTimeMillis()
      log("radio on (direct) at ${freqText(khz)}")
      true
    } catch (t: Throwable) {
      log("engine failed: ${t.message}")
      false
    }
  }

  private fun stopDirect() = synchronized(directLock) {
    encoder?.stop()
    encoder = null
    runCatching { DirectRadio.engine?.stop() }
    live.clear()
  }

  private fun tuneDirect(freq: String): Boolean {
    val khz = (freq.toDouble() * 1000).toInt()
    val e = DirectRadio.engine ?: return false
    if (!radioWanted(this)) setRadioWanted(this, true) // picking a station means "I want to listen"
    val before = live.next
    val ok = if (encoder == null || !isOn(e)) startDirect(khz) else runCatching { e.tune(khz) }.getOrDefault(false)
    if (!ok) { log("could not tune to $freq"); return false }
    stationPrefs.edit().putString("current", freq).apply()
    // the new station's audio reaches the encoder a little after the tune
    liveMark = maxOf(before, live.next) + TUNE_LATENCY_FRAMES
    Thread.sleep(LIVE_TUNE_WAIT_MS) // let some of the new station buffer, so a new player starts at once
    log("tuned to $freq (direct)")
    return true
  }

  private fun isOn(e: IFmEngine) = runCatching { JSONObject(e.status()).optBoolean("on") }.getOrDefault(false)

  /** Watchdog for direct mode: restart if audio stopped; idle-off when nobody listens. */
  private fun directCheck() {
    if ((server?.listeners?.get() ?: 0) > 0) lastListenerAt = System.currentTimeMillis()
    val st = runCatching { JSONObject(DirectRadio.engine!!.status()) }.getOrNull()
    // the capture keeps delivering buffers even if the tuner or audio path is gone (e.g. the FM app
    // took the radio), so check the sound level, not just that frames arrive
    silentChecks = if (st?.optBoolean("on") == true && st.optDouble("rms", 0.0) < SILENT_RMS) silentChecks + 1 else 0
    val flowing = System.currentTimeMillis() - live.lastFrameAt < 5_000 && silentChecks < 2
    growing = flowing
    when {
      !radioWanted(this) -> lastListenerAt = System.currentTimeMillis()
      System.currentTimeMillis() - lastListenerAt > IDLE_MS -> {
        log("nobody listening for ${IDLE_MS / 60_000} min")
        radioOff("nobody was listening")
      }
      System.currentTimeMillis() - lastRestartAt < CHECK_MS -> Unit
      !flowing -> {
        log(if (silentChecks >= 2) "direct audio silent, restarting" else "direct audio stopped, restarting")
        silentChecks = 0
        runCatching { DirectRadio.engine?.forceStop(FmControlService.FM_PKG) }
        stopDirect()
        startDirect()
      }
    }
  }

  private fun freqText(khz: Int) = String.format(java.util.Locale.US, "%.1f", khz / 1000.0)

  private fun directStatusJson(): String {
    val st = runCatching { JSONObject(DirectRadio.engine!!.status()) }.getOrNull()
    engineStatus = st
    val on = st?.optBoolean("on") == true
    val current = st?.optInt("khz")?.takeIf { on && it > 0 }?.let(::freqText)
      ?: stationPrefs.getString("current", null)
    val ps = st?.optString("ps").orEmpty()
    val names = names()
    // learn station names from RDS, like FM-app mode does from its screen
    if (on && current != null && ps.isNotBlank() && names.optString(current) != ps) {
      names.put(current, ps)
      stationPrefs.edit().putString("names", names.toString()).apply()
    }
    return JSONObject().apply {
      put("ok", true)
      put("mode", "direct")
      put("busy", JSONObject.NULL)
      put("live", System.currentTimeMillis() - live.lastFrameAt < 5_000)
      put("radioOn", on)
      put("radioWanted", radioWanted(this@StreamService))
      put("antenna", antenna)
      put("listeners", server?.listeners?.get() ?: 0)
      put("frequency", current ?: JSONObject.NULL)
      put("station", current?.let { names.optString(it).ifEmpty { null } } ?: JSONObject.NULL)
      put("song", st?.optString("rt")?.trim()?.ifEmpty { null }?.takeIf { on } ?: JSONObject.NULL)
      put("stations", JSONArray().apply {
        stationsCache().forEach { f ->
          put(JSONObject().put("f", f).put("name", names.optString(f).ifEmpty { JSONObject.NULL }))
        }
      })
    }.toString()
  }

  // ---- HTTP API ---------------------------------------------------------------

  private fun handleApi(method: String, path: String, query: Map<String, String>): String? = when {
    path == "/status" -> statusJson()
    method != "POST" -> null
    path == "/tune" -> query["f"]?.let { changeResult(tune(it)) } ?: """{"ok":false,"error":"missing f"}"""
    path == "/next" -> changeResult(step(+1))
    path == "/prev" -> changeResult(step(-1))
    path == "/refresh-stations" -> ok(!direct && refreshStations())
    path == "/restart" -> ok(if (direct) { stopDirect(); startDirect() } else restartRecording())
    path == "/radio/on" -> ok(radioOn())
    path == "/radio/off" -> {
      // the caller has just disconnected its player; give the server a moment to notice
      val l = server?.listeners
      val end = System.currentTimeMillis() + 3_000
      while ((l?.get() ?: 0) > 0 && System.currentTimeMillis() < end) Thread.sleep(200)
      val others = l?.get() ?: 0
      if (others > 0) """{"ok":false,"others":$others}""" else ok(radioOff())
    }
    else -> null
  }

  private fun ok(b: Boolean) = """{"ok":$b}"""

  private fun statusJson(): String {
    if (direct) return directStatusJson()
    val st = if (busy == null) rememberState() else lastState
    val names = names()
    val current = st?.frequency ?: stationPrefs.getString("current", null)
    return JSONObject().apply {
      put("ok", FmControlService.instance != null)
      put("busy", busy ?: JSONObject.NULL)
      put("live", growing)
      put("radioOn", st?.playing ?: JSONObject.NULL)
      put("radioWanted", radioWanted(this@StreamService))
      put("antenna", antenna)
      put("listeners", server?.listeners?.get() ?: 0)
      put("frequency", current ?: JSONObject.NULL)
      put("station", current?.let { names.optString(it).ifEmpty { null } } ?: JSONObject.NULL)
      put("song", st?.radioText?.takeIf { st.frequency == current } ?: JSONObject.NULL)
      put("stations", JSONArray().apply {
        stationsCache().forEach { f ->
          put(JSONObject().put("f", f).put("name", names.optString(f).ifEmpty { JSONObject.NULL }))
        }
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
    return Notification.Builder(this, CHANNEL)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle(if (antenna) "FM Streamer · ${listenersText(listenerCount)}" else "Earphones unplugged: plug them back in")
      .setContentText(
        if (antenna) (if (direct) "Direct · " else "") + addresses().joinToString("  ") { "http://$it:${port(this)}" }
        else "The FM radio needs wired earphones as its antenna."
      )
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
    const val DEFAULT_PORT = 8000
    const val CHANNEL = "stream"
    const val CHECK_MS = 20_000L
    const val ROTATE_MS = 60 * 60_000L
    const val KEEP = 2
    const val STATIONS_MS = 30 * 60_000L
    const val MARK_DELAY_MS = 1_000L
    /** Direct mode: AAC bitrate of the live stream (~58 MB per hour). */
    const val BITRATE = 128_000
    /** Direct mode: frames between a tune and the new station's audio reaching the encoder (~0.3 s). */
    const val TUNE_LATENCY_FRAMES = 13
    /** Direct mode: wait after a tune before answering, so the new station is already buffered. */
    const val LIVE_TUNE_WAIT_MS = 800L
    /** Direct mode: below this level (16-bit RMS) the capture is treated as silent (no radio). */
    const val SILENT_RMS = 30.0
    /** Turn the radio off after this long with nobody connected; it comes back on when someone connects. */
    const val IDLE_MS = 5 * 60_000L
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

    /** True when wired (3.5 mm) earphones are plugged in; the FM app uses them as its antenna. */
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

    /** The same status the web page shows (station, song, mode…), for the app screen; null when stopped. */
    fun status(): JSONObject? = current?.let { s -> runCatching { JSONObject(s.statusJson()) }.getOrNull() }

    /** True while the service is running (for the app screen). */
    @Volatile
    var isRunning = false
      private set

    /** Whether streaming should be on; Stop turns it off so a reboot doesn't restart it. */
    fun isEnabled(c: Context) = prefs(c).getBoolean("enabled", true)

    /** False after the web page's Stop turned the radio off; the watchdog then leaves it off. */
    fun radioWanted(c: Context) = prefs(c).getBoolean("radioWanted", true)
    fun setRadioWanted(c: Context, on: Boolean) = prefs(c).edit().putBoolean("radioWanted", on).apply()

    fun start(c: Context) {
      prefs(c).edit().putBoolean("enabled", true).putBoolean("radioWanted", true).apply()
      c.startForegroundService(Intent(c, StreamService::class.java))
    }

    /** Stops everything: the stream server, the watchdog, and the FM app's recording and radio. */
    fun stopAll(c: Context) {
      prefs(c).edit().putBoolean("enabled", false).apply()
      c.stopService(Intent(c, StreamService::class.java))
      logFile(c).appendText("${java.time.LocalDateTime.now().withNano(0)} stopped: radio and recording off\n")
      // direct mode: the engine is the radio; the FM app isn't running
      DirectRadio.engine?.let { e -> thread(isDaemon = true) { runCatching { e.stop() } }; return }
      val fm = FmControlService.instance ?: return
      thread(isDaemon = true) {
        if (!fm.bringToFront()) return@thread
        if (fm.state().recording) { fm.click("button_record"); Thread.sleep(2_000) }
        if (fm.state().playing) fm.click("play_button")
      }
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
