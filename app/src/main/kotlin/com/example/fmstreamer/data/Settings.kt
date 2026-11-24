package com.example.fmstreamer.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The app's few settings, persisted. */
class Settings(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  /** Port of the web page and stream. */
  var port: Int
    get() = prefs.getInt("port", DEFAULT_PORT)
    set(v) { prefs.edit().putInt("port", v).commit() }

  /** Whether streaming should run; Stop turns it off so a reboot doesn't restart it. */
  var enabled: Boolean
    get() = prefs.getBoolean("enabled", true)
    set(v) { prefs.edit().putBoolean("enabled", v).apply() }

  private val _radioWanted = MutableStateFlow(prefs.getBoolean("radioWanted", true))

  /** False after the web page's Stop (or idle-off) turned the radio off. */
  val radioWanted: StateFlow<Boolean> = _radioWanted.asStateFlow()

  fun setRadioWanted(on: Boolean) {
    prefs.edit().putBoolean("radioWanted", on).apply()
    _radioWanted.value = on
  }

  companion object {
    const val DEFAULT_PORT = 8000
  }
}
