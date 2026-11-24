package com.example.fmstreamer.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.Locale

/** A saved station. [label] is the user's name for it, [rds] the name it broadcasts. */
data class Station(val f: String, val label: String?, val rds: String?) {
  val name: String? get() = label ?: rds
}

/**
 * The stations shown on the web page, in order, with names, plus the current station. Names come
 * from the station's own RDS broadcast unless the user gave one in the app.
 */
class Stations(context: Context) {
  private val prefs = context.getSharedPreferences("stations", Context.MODE_PRIVATE)

  private val _all = MutableStateFlow(load())
  val all: StateFlow<List<Station>> = _all.asStateFlow()

  /** Frequencies in order. */
  val frequencies: List<String> get() = _all.value.map { it.f }

  fun name(f: String): String? = _all.value.firstOrNull { it.f == f }?.name ?: json(RDS).optString(f).ifEmpty { null }

  /** Adds [f] in frequency order (after any lower one), so a sorted list stays sorted. */
  @Synchronized fun add(f: String) {
    val l = frequencies.toMutableList()
    if (f in l) return
    val i = l.indexOfFirst { it.toDouble() > f.toDouble() }
    if (i < 0) l.add(f) else l.add(i, f)
    saveList(l)
  }

  @Synchronized fun remove(f: String) = saveList(frequencies - f)

  @Synchronized fun move(f: String, delta: Int) {
    val l = frequencies.toMutableList()
    val i = l.indexOf(f)
    val j = i + delta
    if (i < 0 || j !in l.indices) return
    l.removeAt(i); l.add(j, f)
    saveList(l)
  }

  /** A name the user chose; blank clears it (the station's own RDS name is used again). */
  @Synchronized fun rename(f: String, label: String) {
    val j = json(LABELS)
    if (label.isBlank()) j.remove(f) else j.put(f, label.trim())
    save(LABELS, j.toString())
  }

  /** Remembers the name a station broadcasts (RDS). */
  @Synchronized fun learnRds(f: String, ps: String) {
    val j = json(RDS)
    if (ps.isBlank() || j.optString(f) == ps) return
    j.put(f, ps)
    save(RDS, j.toString())
  }

  var current: String?
    get() = prefs.getString(CURRENT, null)
    set(v) { prefs.edit().putString(CURRENT, v).apply() }

  private fun load(): List<Station> {
    val labels = json(LABELS)
    val rds = json(RDS)
    return prefs.getString(LIST, null).orEmpty().split(",").filter { it.isNotBlank() }.map {
      Station(it, labels.optString(it).ifEmpty { null }, rds.optString(it).ifEmpty { null })
    }
  }

  private fun saveList(l: List<String>) = save(LIST, l.joinToString(","))

  private fun save(key: String, value: String) {
    prefs.edit().putString(key, value).apply()
    _all.value = load()
  }

  private fun json(key: String) = runCatching { JSONObject(prefs.getString(key, "{}")!!) }.getOrDefault(JSONObject())

  companion object {
    private const val LIST = "list"
    private const val LABELS = "labels"
    private const val RDS = "names"
    private const val CURRENT = "current"

    /** "91.9", "104.0": the FM frequency in MHz as used everywhere here; null if not a valid FM frequency. */
    fun normalize(input: String): String? {
      val mhz = input.trim().replace(',', '.').toDoubleOrNull() ?: return null
      if (mhz !in 87.5..108.0) return null
      return String.format(Locale.US, "%.1f", mhz)
    }

    fun fromKhz(khz: Int): String = String.format(Locale.US, "%.1f", khz / 1000.0)
    fun toKhz(f: String): Int = Math.round(f.toDouble() * 1000).toInt()
  }
}
