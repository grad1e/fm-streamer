package com.example.fmstreamer.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The app's few settings, persisted. */
class Settings(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  private val _port = MutableStateFlow(prefs.getInt("port", DEFAULT_PORT))

  /** Port of the web page and stream; the server moves when it changes. */
  val port: StateFlow<Int> = _port.asStateFlow()

  fun setPort(port: Int) {
    prefs.edit().putInt("port", port).apply()
    _port.value = port
  }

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

  private val _publicAddress = MutableStateFlow(prefs.getString("publicAddress", "") ?: "")

  /** The page's own domain (such as radio.example.com), typed in by the owner, for the sign-in details shared with each person. */
  val publicAddress: StateFlow<String> = _publicAddress.asStateFlow()

  fun setPublicAddress(address: String) {
    prefs.edit().putString("publicAddress", address).apply()
    _publicAddress.value = address
  }

  companion object {
    const val DEFAULT_PORT = 8000
  }
}
