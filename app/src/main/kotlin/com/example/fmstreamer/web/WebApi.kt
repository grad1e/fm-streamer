package com.example.fmstreamer.web

import android.util.Log

import com.example.fmstreamer.data.EventLog
import com.example.fmstreamer.data.ListenLog
import com.example.fmstreamer.data.SignedIn
import com.example.fmstreamer.data.Users
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.RadioController
import com.example.fmstreamer.service.StreamState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * The web page's routes:
 *   GET  /, /app.js, …   the page's files (assets/web)
 *   GET  /stream         live AAC audio (?mark= after a station change)
 *   GET  /status         JSON state (station, song, station list, phone battery and network)
 *   GET  /art.png?f=93.5 the lock-screen picture for a station; /icon.png?size=180 the page's icon
 *   POST /tune?f=93.5, /next, /prev, /restart, /radio/on, /radio/off
 *   POST /login          sign in from the internet (name and password in the body)
 * From the internet, all but a few plain files need a signed-in phone (see [SignInGate]).
 */
class WebApi(
  private val assets: WebAssets,
  private val audio: AudioStream,
  private val radio: RadioController,
  private val battery: PhoneBattery,
  private val listens: ListenLog,
  private val state: StateFlow<StreamState>,
  /** A player connected: turn the radio on if it was off. */
  private val onListener: suspend () -> Unit,
  /** The people who may listen from the internet. */
  private val users: Users,
  log: EventLog,
) {
  private val artwork = Artwork()
  private val gate = SignInGate(users, assets, log)

  /**
   * A station's picture for the lock screen: its frequency on flaps, its name under them. Only for
   * the playing frequency or a saved one, in a few fixed sizes, so a stranger can't keep the phone
   * busy drawing pictures.
   */
  private suspend fun art(req: Request): Response {
    val s = state.value
    val size = size(req) ?: return Response.notFound
    val asked = req.query["f"]
    val f = when {
      asked == null -> s.radio.frequency
      asked == s.radio.frequency || s.stations.any { it.f == asked } -> asked
      else -> return Response.notFound
    } ?: return icon(size)
    val name = if (f == s.radio.frequency) s.stationName else s.stations.firstOrNull { it.f == f }?.name
    return png(withContext(Dispatchers.Default) { artwork.station(f, name, size) })
  }

  private suspend fun icon(size: Int) = png(withContext(Dispatchers.Default) { artwork.icon(size) })

  /** The asked picture size: one of [SIZES] (512 if none asked), else null. */
  private fun size(req: Request): Int? {
    val asked = req.query["size"] ?: return 512
    return asked.toIntOrNull()?.takeIf { it in SIZES }
  }

  private fun png(bytes: ByteArray) = Response.Body("image/png", bytes, headers = mapOf("Cache-Control" to "max-age=3600"))

  suspend fun route(req: Request): Response = when (val verdict = gate.check(req)) {
    is SignInGate.Verdict.Answer -> verdict.response
    is SignInGate.Verdict.Through -> when {
      // who this request was let in as, from the check itself
      req.path == "/stream" -> probe(req) ?: stream(req, verdict.who)
      req.path == "/status" -> Response.json(statusJson(state.value))
      req.path == "/art.png" -> art(req)
      req.path == "/icon.png" -> size(req)?.let { icon(it) } ?: Response.notFound
      req.method == "POST" -> post(req) ?: Response.notFound
      else -> assets.get(req.path)?.let { withHeaders(it, gate.renewal(req, verdict)) } ?: Response.notFound
    }
  }

  /**
   * Safari (iPhone, Mac) asks for a small byte range ("Range: bytes=0-1") before it plays, then
   * opens the real stream. Streaming endlessly to that check made every iPhone count as two
   * listeners and use twice the data, so it gets just the bytes it asked for, as the HTTP standard
   * expects for a range, and isn't counted. Null: not such a check, or no audio yet (the radio is
   * off), in which case it's served as a normal stream as before.
   */
  private suspend fun probe(req: Request): Response? {
    val m = BOUNDED_RANGE.matchEntire(req.headers["range"]?.trim() ?: return null) ?: return null
    val start = m.groupValues[1].toLongOrNull() ?: return null
    val end = m.groupValues[2].toLongOrNull()?.takeIf { it >= start } ?: return null
    val bytes = audio.sample((end - start + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) ?: return null
    Log.i(TAG, "stream range check: ${req.headers["range"]} answered with ${bytes.size} bytes")
    return Response.Body(
      "audio/aac", bytes, "206 Partial Content",
      mapOf("Content-Range" to "bytes $start-${start + bytes.size - 1}/*"),
    )
  }

  /** [who]: the person signed in on a phone from the internet; null on the home Wi-Fi. */
  private fun stream(req: Request, who: SignedIn?) = Response.Stream("audio/aac") { out ->
    onListener()
    val key = listens.connected(req.clientAddress(), deviceName(req.headers["user-agent"]), who?.name)
    val started = System.currentTimeMillis()
    // One line per player connection, to see what each browser opens (adb logcat -s WebApi).
    Log.i(TAG, "stream open: $key range=${req.headers["range"]} ua=${req.headers["user-agent"]}")
    try {
      val mark = req.query["mark"]?.toLongOrNull()
      if (who != null) {
        // removing the person or giving them a new password cuts this listener off too, not just
        // new requests, also when done while this stream was starting (the radio takes a few seconds)
        coroutineScope {
          val sending = launch { audio.send(out, mark) }
          val watch = launch { users.sessions.first { who.session !in it }; sending.cancel() }
          sending.join()
          watch.cancel()
        }
      } else {
        audio.send(out, mark)
      }
    } finally {
      listens.disconnected(key)
      Log.i(TAG, "stream closed: $key after ${(System.currentTimeMillis() - started) / 1000} s")
    }
  }

  private suspend fun post(req: Request): Response? = when (req.path) {
    "/tune" -> req.query["f"]?.let { changed(radio.tune(it)) } ?: Response.json("""{"ok":false,"error":"missing f"}""")
    "/next" -> changed(radio.step(+1))
    "/prev" -> changed(radio.step(-1))
    "/restart" -> ok(radio.restart())
    "/radio/on" -> ok(radio.turnOn("from the web page"))
    "/radio/off" -> radioOff()
    else -> null
  }

  /** Stop on the web page: the caller has just dropped its player; keep the radio on for anyone else. */
  private suspend fun radioOff(): Response {
    withTimeoutOrNull(OTHERS_WAIT_MS) { audio.listeners.first { it == 0 } }
    val others = audio.listeners.value
    if (others > 0) return Response.json("""{"ok":false,"others":$others}""")
    radio.turnOff("from the web page")
    return ok(true)
  }

  private fun withHeaders(body: Response.Body, headers: Map<String, String>) =
    if (headers.isEmpty()) body else Response.Body(body.type, body.bytes, body.status, body.headers + headers)

  private fun ok(b: Boolean) = Response.json("""{"ok":$b}""")

  private fun changed(ok: Boolean): Response {
    val mark = radio.lastTuneMark
    return Response.json(if (ok && mark != null) """{"ok":true,"mark":$mark}""" else """{"ok":$ok}""")
  }

  private fun statusJson(s: StreamState): String = JSONObject().apply {
    put("ok", s.engineConnected) // false: Shizuku isn't running, the page asks for attention
    put("busy", JSONObject.NULL)
    put("live", s.live)
    put("radioOn", s.radio.on)
    put("radioWanted", s.radioWanted)
    put("antenna", s.antenna)
    put("listeners", s.listeners)
    // how the radio phone reaches the internet, shown beside its battery
    put("network", if (s.mobileData) "mobile" else "wifi")
    put("battery", battery.read()?.let { JSONObject().put("percent", it.percent).put("charging", it.charging) } ?: JSONObject.NULL)
    put("frequency", s.radio.frequency ?: JSONObject.NULL)
    put("station", s.stationName ?: JSONObject.NULL)
    put("song", s.song ?: JSONObject.NULL)
    put("details", details(s) ?: JSONObject.NULL)
    put("stations", JSONArray().apply {
      s.stations.forEach { st -> put(JSONObject().put("f", st.f).put("name", st.name ?: JSONObject.NULL)) }
    })
  }.toString()

  /** Technical details of the playing station; null while the radio is off. */
  private fun details(s: StreamState): JSONObject? = if (!s.radio.on) null else JSONObject().apply {
    put("broadcastName", s.radio.ps.ifEmpty { null } ?: JSONObject.NULL)
    put("levelDb", s.radio.levelDb ?: JSONObject.NULL)
    put("signalDbm", s.radio.signalDbm ?: JSONObject.NULL)
    s.format?.let {
      put("codec", it.codec)
      put("kbps", it.kbps)
      put("sampleRate", it.sampleRate)
      put("channels", it.channels)
    }
  }

  private companion object {
    const val OTHERS_WAIT_MS = 3_000L
    const val TAG = "WebApi"
    /** The picture sizes the page asks for: favicon, iPhone icon, manifest icons, lock screen. */
    val SIZES = setOf(96, 180, 192, 256, 512)
    /** A byte range with an end ("bytes=0-1"): a player's check, not a request to play. */
    val BOUNDED_RANGE = Regex("bytes=(\\d+)-(\\d+)")
  }
}
