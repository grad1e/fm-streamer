package com.example.fmstreamer.web

import com.example.fmstreamer.data.ListenLog
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.RadioController
import com.example.fmstreamer.service.StreamState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * The web page's routes:
 *   GET  /, /app.js, …   the page's files (assets/web)
 *   GET  /stream         live AAC audio (?mark= after a station change)
 *   GET  /status         JSON state (station, song, station list, phone battery)
 *   POST /tune?f=93.5, /next, /prev, /restart, /radio/on, /radio/off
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
) {
  suspend fun route(req: Request): Response = when {
    req.path == "/stream" -> Response.Stream("audio/aac") { out ->
      onListener()
      val key = listens.connected(clientAddress(req), deviceName(req.headers["user-agent"]))
      try {
        audio.send(out, req.query["mark"]?.toLongOrNull())
      } finally {
        listens.disconnected(key)
      }
    }
    req.path == "/status" -> Response.json(statusJson(state.value))
    req.method == "POST" -> post(req) ?: Response.notFound
    else -> assets.get(req.path) ?: Response.notFound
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

  /**
   * The listener's IP. Behind a proxy on the phone itself (such as Tailscale Serve), the one it
   * forwards: the last X-Forwarded-For entry, the one the proxy added. Earlier entries come from
   * the client and could say anything.
   */
  private fun clientAddress(req: Request): String {
    val direct = req.client.removePrefix("::ffff:")
    val forwarded = req.headers["x-forwarded-for"]?.substringAfterLast(',')?.trim()?.takeIf { it.isNotEmpty() }
    return if (forwarded != null && req.loopback) forwarded else direct
  }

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
    put("battery", battery.read()?.let { JSONObject().put("percent", it.percent).put("charging", it.charging) } ?: JSONObject.NULL)
    put("frequency", s.radio.frequency ?: JSONObject.NULL)
    put("station", s.stationName ?: JSONObject.NULL)
    put("song", s.song ?: JSONObject.NULL)
    put("stations", JSONArray().apply {
      s.stations.forEach { st -> put(JSONObject().put("f", st.f).put("name", st.name ?: JSONObject.NULL)) }
    })
  }.toString()

  private companion object {
    const val OTHERS_WAIT_MS = 3_000L
  }
}
