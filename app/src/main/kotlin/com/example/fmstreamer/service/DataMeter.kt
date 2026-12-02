package com.example.fmstreamer.service

import android.content.Context
import android.net.TrafficStats
import android.os.SystemClock
import com.example.fmstreamer.radio.PhoneNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** How much data the phone uses: its upload speed now, and today's totals per network. */
data class DataUse(
  /** What the phone is sending now (mostly the stream, plus Tailscale), or null while not streaming. */
  val sendingKbps: Int? = null,
  /** Sent plus received over mobile data today. */
  val mobileTodayBytes: Long = 0,
  /** Sent plus received over Wi-Fi today. */
  val wifiTodayBytes: Long = 0,
  /** The phone's internet goes over mobile data now. */
  val onMobile: Boolean = false,
  /** The day the totals are for (yyyy-MM-dd). */
  val day: String = today(),
) {
  /** These totals, or zero when they are from an earlier day (nothing has streamed since midnight). */
  fun forToday(): DataUse = if (day == today()) this else copy(mobileTodayBytes = 0, wifiTodayBytes = 0, day = today())
}

/** One day's data use, sent plus received. */
data class DayData(val mobileBytes: Long, val wifiBytes: Long)

private fun today() = LocalDate.now().toString()

/**
 * Measures the phone's network traffic while streaming runs, from Android's whole-device
 * counters. Both the per-app and the device counters also count the loopback hop between the web
 * server and the in-app Tailscale node, so every tailnet listener would count twice; the
 * loopback interface's own counters are taken off. The phone is
 * used only as the radio, so the whole-device numbers are the stream plus Tailscale, and what
 * the SIM is billed for. Today's totals are kept per network, saved, and start again at
 * midnight; each finished day's totals go into a history of the last [KEEP_DAYS] days for the
 * Listening calendar.
 */
class DataMeter(context: Context, private val network: PhoneNetwork) {
  private val prefs = context.getSharedPreferences("data_use", Context.MODE_PRIVATE)
  private val history = MutableStateFlow(savedHistory()) // before _use: saved() may add to it
  private val _use = MutableStateFlow(saved())
  val use: StateFlow<DataUse> = _use.asStateFlow()

  private val _days = MutableStateFlow(daysOf(history.value, _use.value))
  /** Data use per day (yyyy-MM-dd), the last [KEEP_DAYS] days, today's running totals included. */
  val days: StateFlow<Map<String, DayData>> = _days.asStateFlow()

  /** Changes [_use], and [days] with it. */
  private fun updateUse(change: (DataUse) -> DataUse) {
    _use.update(change)
    _days.value = daysOf(history.value, _use.value)
  }

  private fun daysOf(h: Map<String, DayData>, u: DataUse): Map<String, DayData> =
    if (u.mobileTodayBytes + u.wifiTodayBytes > 0) h + (u.day to DayData(u.mobileTodayBytes, u.wifiTodayBytes)) else h

  /** Samples the counters until cancelled. The counters are binder calls, so this runs on IO. */
  suspend fun run() = withContext(Dispatchers.IO) {
    launch { network.mobileData().collect { on -> updateUse { it.copy(onMobile = on) } } }
    var lastTotal = total() ?: return@withContext
    var lastMobile = mobile() ?: return@withContext
    var lastSent = sent() ?: return@withContext
    var lastAt = SystemClock.elapsedRealtime()
    var kbps = 0.0
    var sinceSave = 0
    try {
      while (true) {
        delay(SAMPLE_MS)
        val total = total() ?: continue
        val mobile = mobile() ?: continue
        val sent = sent() ?: continue
        val at = SystemClock.elapsedRealtime()
        val usedMobile = (mobile - lastMobile).coerceAtLeast(0)
        val usedWifi = (total - lastTotal - usedMobile).coerceAtLeast(0)
        val rate = (sent - lastSent).coerceAtLeast(0) * 8.0 / (at - lastAt).coerceAtLeast(1) // bits per ms = kbps
        kbps = if (kbps == 0.0) rate else kbps + SMOOTHING * (rate - kbps)
        lastTotal = total; lastMobile = mobile; lastSent = sent; lastAt = at

        rollOver()
        updateUse {
          it.copy(
            sendingKbps = kbps.toInt(),
            mobileTodayBytes = it.mobileTodayBytes + usedMobile,
            wifiTodayBytes = it.wifiTodayBytes + usedWifi,
          )
        }
        if (++sinceSave * SAMPLE_MS >= SAVE_MS) { save(); sinceSave = 0 }
      }
    } finally {
      withContext(NonCancellable) {
        save()
        updateUse { it.copy(sendingKbps = null) }
      }
    }
  }

  // The device totals include loopback on this phone (seen: Wi-Fi 191 kbps plus loopback
  // 167 kbps for one listener), so take the loopback interface off.

  /** Sent plus received on every network but loopback (Wi-Fi, mobile data…). */
  private fun total(): Long? = sent()?.let { s -> counter(TrafficStats.getTotalRxBytes(), TrafficStats.getRxBytes(LOOPBACK))?.plus(s) }
  private fun mobile(): Long? = TrafficStats.getMobileTxBytes().takeIf { it >= 0 }
    ?.let { t -> TrafficStats.getMobileRxBytes().takeIf { it >= 0 }?.plus(t) }
  private fun sent(): Long? = counter(TrafficStats.getTotalTxBytes(), TrafficStats.getTxBytes(LOOPBACK))

  /** A device counter minus its loopback part; null when the phone doesn't report it. */
  private fun counter(all: Long, loopback: Long): Long? = all.takeIf { it >= 0 }?.minus(loopback.coerceAtLeast(0))

  /** Starts today's totals again when the day has changed. */
  private fun rollOver() {
    if (_use.value.day == today()) return
    archive(_use.value)
    updateUse { it.forToday() }
    save()
  }

  private fun save() {
    val use = _use.value
    prefs.edit().putString(DAY, use.day).putLong(MOBILE, use.mobileTodayBytes).putLong(WIFI, use.wifiTodayBytes).apply()
  }

  private fun saved(): DataUse {
    val day = prefs.getString(DAY, null) ?: return DataUse()
    val use = DataUse(mobileTodayBytes = prefs.getLong(MOBILE, 0), wifiTodayBytes = prefs.getLong(WIFI, 0), day = day)
    if (day == today()) return use
    archive(use) // saved on an earlier day (the phone wasn't streaming at midnight)
    return use.forToday()
  }

  /** Puts a finished day's totals into the history, drops days past [KEEP_DAYS], and saves it. */
  private fun archive(use: DataUse) {
    if (use.mobileTodayBytes + use.wifiTodayBytes == 0L) return
    val oldest = LocalDate.now().minusDays(KEEP_DAYS - 1).toString() // yyyy-MM-dd sorts as text
    history.update { h ->
      (h + (use.day to DayData(use.mobileTodayBytes, use.wifiTodayBytes))).filterKeys { it >= oldest }
    }
    val json = JSONObject()
    history.value.forEach { (day, d) -> json.put(day, JSONArray().put(d.mobileBytes).put(d.wifiBytes)) }
    prefs.edit().putString(HISTORY, json.toString()).apply()
  }

  /** The saved history; a day that can't be read is skipped, not the whole history. */
  private fun savedHistory(): Map<String, DayData> {
    val json = runCatching { JSONObject(prefs.getString(HISTORY, null) ?: return emptyMap()) }.getOrElse { return emptyMap() }
    val oldest = LocalDate.now().minusDays(KEEP_DAYS - 1).toString()
    return json.keys().asSequence().filter { it >= oldest }.mapNotNull { day ->
      runCatching { json.getJSONArray(day).let { day to DayData(it.getLong(0), it.getLong(1)) } }.getOrNull()
    }.toMap()
  }

  private companion object {
    const val LOOPBACK = "lo"
    const val SAMPLE_MS = 2_000L
    const val SAVE_MS = 30_000L
    /** How fast the shown speed follows a change (0–1): steady numbers, still live. */
    const val SMOOTHING = 0.4
    const val DAY = "day"
    const val MOBILE = "mobile"
    const val WIFI = "wifi"
    const val HISTORY = "history"
    /** As long as the listening history ([com.example.fmstreamer.data.ListenLog] keeps 30 days). */
    const val KEEP_DAYS = 30L
  }
}
