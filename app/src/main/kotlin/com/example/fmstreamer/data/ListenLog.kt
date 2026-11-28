package com.example.fmstreamer.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One device listening: from its first audio connection until it has had none for a little while. */
data class Listen(
  val start: Long,
  /** Null while it's still listening. */
  val end: Long?,
  /** From the browser's User-Agent, such as "Android 14 · Chrome". */
  val device: String,
  /** The device's IP address. */
  val address: String,
  /** Stations heard, in order. */
  val stations: List<String>,
)

/**
 * Who listened, when, for how long and to what: a text file (one JSON object per line) that
 * survives restarts, keeping the last [KEEP_DAYS] days.
 *
 * A device is the pair (IP address, User-Agent). The page opens a new audio connection on every
 * station change and reconnect, so a listen only ends once its device has had no connection for
 * [GRACE_MS]; [closeIdle] has to be called regularly for that.
 */
class ListenLog(context: Context) {
  private val file = File(context.filesDir, "listens.jsonl")

  private class Open(val start: Long, val device: String, val address: String, val stations: MutableList<String>) {
    var players = 0
    var lastDrop = 0L
  }

  private val open = LinkedHashMap<String, Open>()
  private var finished: List<Listen> = load() // newest first
  private var station: String? = null

  private val _all = MutableStateFlow(finished)

  /** Listening now first, then finished listens, newest first. */
  val all: StateFlow<List<Listen>> = _all.asStateFlow()

  /** A player connected. Returns the key to pass to [disconnected]. */
  @Synchronized fun connected(address: String, device: String): String {
    val key = "$address|$device"
    val listen = open.getOrPut(key) {
      Open(System.currentTimeMillis(), device, address, listOfNotNull(station).toMutableList())
    }
    listen.players++
    publish()
    return key
  }

  @Synchronized fun disconnected(key: String) {
    val listen = open[key] ?: return
    listen.players--
    if (listen.players == 0) listen.lastDrop = System.currentTimeMillis()
  }

  /** The station on air changed (null: the radio is off). */
  @Synchronized fun stationChanged(name: String?) {
    station = name
    if (name == null) return
    open.values.forEach { if (it.stations.lastOrNull() != name) it.stations += name }
    publish()
  }

  /** Ends listens whose device has been gone for [GRACE_MS]; with [all], ends every listen (streaming stopped). */
  @Synchronized fun closeIdle(all: Boolean = false) {
    val now = System.currentTimeMillis()
    val done = open.filterValues { all || (it.players == 0 && now - it.lastDrop > GRACE_MS) }
    if (done.isEmpty()) return
    done.forEach { (key, o) ->
      open.remove(key)
      val end = if (o.players == 0) o.lastDrop else now
      if (end - o.start >= MIN_MS) save(Listen(o.start, end, o.device, o.address, o.stations.toList()))
    }
    publish()
  }

  private fun save(listen: Listen) {
    val cutoff = System.currentTimeMillis() - KEEP_DAYS * DAY_MS
    val expired = finished.any { it.start < cutoff }
    finished = (listOf(listen) + finished).filter { it.start >= cutoff }
    if (expired) file.writeText(finished.reversed().joinToString("") { toJson(it) + "\n" })
    else file.appendText(toJson(listen) + "\n")
  }

  private fun publish() {
    val now = open.values.reversed().map { Listen(it.start, null, it.device, it.address, it.stations.toList()) }
    _all.value = now + finished
  }

  private fun load(): List<Listen> {
    if (!file.exists()) return emptyList()
    val cutoff = System.currentTimeMillis() - KEEP_DAYS * DAY_MS
    return file.readLines().mapNotNull { line -> runCatching { fromJson(JSONObject(line)) }.getOrNull() }
      .filter { it.start >= cutoff }
      .reversed()
  }

  private fun toJson(l: Listen) = JSONObject()
    .put("start", l.start).put("end", l.end).put("device", l.device).put("address", l.address)
    .put("stations", JSONArray(l.stations)).toString()

  private fun fromJson(j: JSONObject): Listen {
    val stations = j.optJSONArray("stations") ?: JSONArray()
    return Listen(
      start = j.getLong("start"),
      end = j.getLong("end"),
      device = j.optString("device"),
      address = j.optString("address"),
      stations = List(stations.length()) { stations.getString(it) },
    )
  }

  private companion object {
    /** A device that reconnects within this time continues the same listen. */
    const val GRACE_MS = 60_000L
    /** Shorter listens (a page opened and closed, a browser probing the stream) aren't kept. */
    const val MIN_MS = 10_000L
    const val KEEP_DAYS = 30
    const val DAY_MS = 24 * 60 * 60 * 1000L
  }
}
