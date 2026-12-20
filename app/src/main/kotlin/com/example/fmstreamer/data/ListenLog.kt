package com.example.fmstreamer.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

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
  /** The person signed in, for a listener from the internet; null on the home Wi-Fi. */
  val user: String? = null,
)

/**
 * Who listened, when, for how long and to what: a text file (one JSON object per line) that
 * survives restarts, keeping the last [KEEP_DAYS] days.
 *
 * A device is the pair (IP address, User-Agent), plus the person signed in on it. The page opens a new audio connection on every
 * station change and reconnect, so a listen only ends once its device has had no connection for
 * [GRACE_MS]; [closeIdle] has to be called regularly for that.
 *
 * Thread-safe: socket threads call [connected] and [disconnected]; the streaming run calls the
 * rest. [closeIdle] writes the file, so call it off the main thread.
 */
class ListenLog(context: Context, private val log: EventLog) {
  private val file = File(context.filesDir, "listens.jsonl")

  /** The station on air: [f] identifies it, [label] is how the history shows it. */
  private data class OnAir(val f: String, val label: String)

  private class Open(val start: Long, val device: String, val address: String, val user: String?) {
    val stations = mutableListOf<String>()
    var lastF: String? = null
    var players = 0
    var lastDrop = 0L

    /** Same frequency: keep one entry (a rename just updates it). New frequency: a new entry. */
    fun heard(s: OnAir) {
      when {
        s.f == lastF -> stations[stations.lastIndex] = s.label
        stations.size < MAX_STATIONS -> { stations += s.label; lastF = s.f }
      }
    }
  }

  private val open = LinkedHashMap<String, Open>()
  /** The file still holds lines older than [KEEP_DAYS]; the next write rewrites it. Set by [load]. */
  private var compact = false
  private var finished: List<Listen> = load() // newest first
  private var station: OnAir? = null
  private val writeLock = Any()

  private val _all = MutableStateFlow(finished)

  /** Listening now first, then finished listens, newest first. */
  val all: StateFlow<List<Listen>> = _all.asStateFlow()

  /** A player connected. Returns the key to pass to [disconnected]. */
  @Synchronized fun connected(address: String, device: String, user: String? = null): String {
    val key = "$address|$device|${user.orEmpty()}"
    val listen = open.getOrPut(key) { Open(System.currentTimeMillis(), device, address, user) }
    if (listen.players == 0) station?.let(listen::heard) // back within the grace period: catch up
    listen.players++
    publish()
    return key
  }

  @Synchronized fun disconnected(key: String) {
    val listen = open[key] ?: return
    listen.players--
    if (listen.players == 0) listen.lastDrop = System.currentTimeMillis()
  }

  /**
   * The station on air changed: [f] is its frequency (null: the radio is off) and [label] how to
   * show it. Only devices connected now hear it; one waiting out its grace period doesn't.
   */
  @Synchronized fun stationChanged(f: String?, label: String) {
    station = f?.let { OnAir(it, label) }
    val s = station ?: return
    open.values.forEach { if (it.players > 0) it.heard(s) }
    publish()
  }

  /**
   * Ends listens whose device has been gone for [GRACE_MS]; with [all], ends every listen
   * (streaming stopped). Writes the file, so call it off the main thread. A failed write is
   * logged and the listens stay in memory; it never throws.
   */
  fun closeIdle(all: Boolean = false) = synchronized(writeLock) { // writes land in the order they were decided
    val write = endListens(all) ?: return
    write() // outside the main lock, so connecting players never wait on the disk
  }

  /** Updates the lists; returns the file write to do, or null when nothing ended. */
  @Synchronized private fun endListens(all: Boolean): (() -> Unit)? {
    val now = System.currentTimeMillis()
    val done = open.filterValues { all || (it.players == 0 && now - it.lastDrop > GRACE_MS) }
    if (done.isEmpty()) return null
    val ended = done.mapNotNull { (key, o) ->
      open.remove(key)
      val end = if (o.players == 0) o.lastDrop else now
      Listen(o.start, end, o.device, o.address, o.stations.toList(), o.user).takeIf { end - o.start >= MIN_MS }
    }
    val cutoff = now - KEEP_DAYS * DAY_MS
    val rewrite = compact || finished.any { it.start < cutoff }
    finished = (ended.sortedByDescending { it.start } + finished).filter { it.start >= cutoff }
    compact = false
    publish()
    if (ended.isEmpty()) return null
    val keep = finished
    return if (rewrite) ({ rewrite(keep) }) else ({ append(ended) })
  }

  /** Replaces the whole file atomically, so a crash part-way can't empty the history. */
  private fun rewrite(listens: List<Listen>) {
    val atomic = AtomicFile(file)
    var out: FileOutputStream? = null
    try {
      out = atomic.startWrite()
      out.write(listens.reversed().joinToString("") { toJson(it) + "\n" }.toByteArray())
      atomic.finishWrite(out)
    } catch (e: IOException) {
      out?.let(atomic::failWrite)
      log.add("couldn't save the listening history: ${e.message}")
    }
  }

  /** A crash mid-append can leave one half line, which [load] skips. */
  private fun append(listens: List<Listen>) {
    try {
      file.appendText(listens.joinToString("") { toJson(it) + "\n" })
    } catch (e: IOException) {
      log.add("couldn't save the listening history: ${e.message}")
    }
  }

  private fun publish() {
    val now = open.values.reversed().map { Listen(it.start, null, it.device, it.address, it.stations.toList(), it.user) }
    _all.value = now + finished
  }

  private fun load(): List<Listen> {
    if (!file.exists()) return emptyList()
    val cutoff = System.currentTimeMillis() - KEEP_DAYS * DAY_MS
    val all = runCatching { file.readLines() }.getOrDefault(emptyList())
      .mapNotNull { line -> runCatching { fromJson(JSONObject(line)) }.getOrNull() }
    val kept = all.filter { it.start >= cutoff }
    compact = kept.size < all.size
    return kept.reversed()
  }

  private fun toJson(l: Listen) = JSONObject()
    .put("start", l.start).put("end", l.end).put("device", l.device).put("address", l.address)
    .put("stations", JSONArray(l.stations)).put("user", l.user ?: JSONObject.NULL).toString()

  private fun fromJson(j: JSONObject): Listen {
    val stations = j.optJSONArray("stations") ?: JSONArray()
    return Listen(
      start = j.getLong("start"),
      end = j.getLong("end"),
      device = j.optString("device"),
      address = j.optString("address"),
      // older entries named unsaved stations "91.9 FM"; show them like new ones
      stations = List(stations.length()) { stations.getString(it).replace(OLD_UNIT, "$1 MHz") },
      user = if (j.isNull("user")) null else j.optString("user").ifEmpty { null },
    )
  }

  private companion object {
    /** A device that reconnects within this time continues the same listen. */
    const val GRACE_MS = 60_000L
    /** Shorter listens (a page opened and closed, a browser probing the stream) aren't kept. */
    const val MIN_MS = 10_000L
    const val KEEP_DAYS = 30
    const val DAY_MS = 24 * 60 * 60 * 1000L
    /** Stations kept per listen; more changes than this in one listen aren't recorded. */
    const val MAX_STATIONS = 50
    val OLD_UNIT = Regex("""^(\d{2,3}\.\d) FM$""")
  }
}
