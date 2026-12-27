package com.grad1e.fmlistener.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A few saved strings. Android: SharedPreferences. iOS: NSUserDefaults. */
interface Store {
  fun get(key: String): String?
  fun set(key: String, value: String?)
}

/** An HTTP client on the platform's engine: OkHttp on Android, NSURLSession on iOS. */
internal expect fun platformClient(block: HttpClientConfig<*>.() -> Unit): HttpClient

/** Which radio to use and the sign-in cookie for it. Both survive restarts. */
class Session(private val store: Store) {
  private val _address = MutableStateFlow(store.get(ADDRESS))

  /** The radio's base URL, like `https://radio.example.com`. Null until set up. */
  val address: StateFlow<String?> = _address.asStateFlow()

  fun base(): String = _address.value ?: error("no radio address yet")

  fun cookie(): String? = store.get(COOKIE)

  fun saveCookie(value: String?) = store.set(COOKIE, value)

  /** A saved choice, like the volume levelling. Kept when the radio is changed. */
  fun choice(key: String): String? = store.get(key)

  fun saveChoice(key: String, value: String) = store.set(key, value)

  fun save(address: String) {
    if (address != _address.value) saveCookie(null)
    store.set(ADDRESS, address)
    _address.value = address
  }

  fun forget() {
    saveCookie(null)
    store.set(ADDRESS, null)
    _address.value = null
  }

  /** The audio URL. [mark]: start at this frame after a station change. */
  fun streamUrl(mark: Long? = null): String = "${base()}/stream" + (mark?.let { "?mark=$it" } ?: "")

  fun artUrl(frequency: String): String = "${base()}/art.png?f=$frequency&size=512"

  /** Headers the audio player and the lock-screen picture need. */
  fun headers(): Map<String, String> = cookie()?.let { mapOf("Cookie" to "${RadioApi.COOKIE}=$it") } ?: emptyMap()

  companion object {
    private const val ADDRESS = "address"
    private const val COOKIE = "cookie"

    /**
     * Turns what the person typed into a base URL. A bare name gets `https://`; an IP address or
     * a name with a port (the home Wi-Fi) gets `http://`.
     */
    fun normalize(typed: String): String? {
      var s = typed.trim().trimEnd('/')
      if (s.isEmpty() || s.contains(' ')) return null
      if (!s.startsWith("http://") && !s.startsWith("https://")) {
        val host = s.substringBefore('/').substringBefore(':')
        val local = host.all { it.isDigit() || it == '.' } || host.endsWith(".local") || s.substringBefore('/').contains(':')
        s = (if (local) "http://" else "https://") + s
      }
      return s
    }
  }
}
