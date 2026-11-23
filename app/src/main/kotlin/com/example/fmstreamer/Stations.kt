package com.example.fmstreamer

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * The stations shown on the web page, in order, with names. Names come from the station's own
 * RDS broadcast unless the user gave one in the app.
 */
class Stations(c: Context) {
  data class Station(val f: String, val label: String?, val rds: String?) {
    val name: String? get() = label ?: rds
  }

  private val prefs = c.getSharedPreferences("stations", Context.MODE_PRIVATE)

  fun list(): List<String> = prefs.getString("list", null)?.split(",")?.filter { it.isNotBlank() }.orEmpty()

  fun all(): List<Station> {
    val labels = json("labels")
    val rds = json("names")
    return list().map { Station(it, labels.optString(it).ifEmpty { null }, rds.optString(it).ifEmpty { null }) }
  }

  fun name(f: String): String? = json("labels").optString(f).ifEmpty { null } ?: json("names").optString(f).ifEmpty { null }

  @Synchronized fun add(f: String) {
    val l = list().toMutableList()
    if (f in l) return
    // in frequency order (after any lower one), so a sorted list stays sorted
    val i = l.indexOfFirst { it.toDouble() > f.toDouble() }
    if (i < 0) l.add(f) else l.add(i, f)
    save(l)
  }

  @Synchronized fun remove(f: String) = save(list() - f)

  @Synchronized fun move(f: String, delta: Int) {
    val l = list().toMutableList()
    val i = l.indexOf(f)
    val j = i + delta
    if (i < 0 || j !in l.indices) return
    l.removeAt(i); l.add(j, f)
    save(l)
  }

  /** A name the user chose; blank clears it (the station's own RDS name is used again). */
  @Synchronized fun rename(f: String, label: String) {
    val j = json("labels")
    if (label.isBlank()) j.remove(f) else j.put(f, label.trim())
    prefs.edit().putString("labels", j.toString()).apply()
  }

  /** Remembers the name a station broadcasts (RDS). */
  @Synchronized fun learnRds(f: String, ps: String) {
    val j = json("names")
    if (ps.isBlank() || j.optString(f) == ps) return
    j.put(f, ps)
    prefs.edit().putString("names", j.toString()).apply()
  }

  var current: String?
    get() = prefs.getString("current", null)
    set(v) { prefs.edit().putString("current", v).apply() }

  private fun save(l: List<String>) = prefs.edit().putString("list", l.joinToString(",")).apply()
  private fun json(key: String) = runCatching { JSONObject(prefs.getString(key, "{}")!!) }.getOrDefault(JSONObject())

  companion object {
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
