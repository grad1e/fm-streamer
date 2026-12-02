package com.example.fmstreamer.data

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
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

  private val _familyKey = MutableStateFlow(prefs.getString("familyKey", null))

  /**
   * The family key: the page only answers requests from the internet (through the in-app
   * Tailscale node) that carry it, from the family link or the cookie that link leaves. Null until
   * the owner makes one: until then the page is closed to the internet. Never log it.
   */
  val familyKey: StateFlow<String?> = _familyKey.asStateFlow()

  /** Makes a new family key; the old one stops working at once. */
  fun newFamilyKey(): String {
    val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
    val key = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    prefs.edit().putString("familyKey", key).apply()
    _familyKey.value = key
    return key
  }

  private val _publicAddress = MutableStateFlow(prefs.getString("publicAddress", "") ?: "")

  /** The page's own domain (such as radio.example.com), typed in by the owner, for the family link. */
  val publicAddress: StateFlow<String> = _publicAddress.asStateFlow()

  fun setPublicAddress(address: String) {
    prefs.edit().putString("publicAddress", address).apply()
    _publicAddress.value = address
  }

  companion object {
    const val DEFAULT_PORT = 8000
    private const val KEY_BYTES = 18 // 144 random bits, 24 characters
  }
}
