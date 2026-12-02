package com.example.fmstreamer.web

import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * Keeps the page private on the internet. Requests from the internet reach the web server through
 * the in-app Tailscale node, on 127.0.0.1 ([Request.loopback]); those need the family key. The
 * family link (`/?key=…`) checks the key once and leaves it as a cookie, which the browser then
 * sends with every request (the page, the audio, station changes). Requests on the home Wi-Fi
 * come straight to the phone's Wi-Fi address and need no key. With no key made yet, the page is
 * closed to the internet.
 */
class FamilyGate(private val key: StateFlow<String?>, private val assets: WebAssets) {

  /** Null: let the request through. Otherwise its answer: the private page, a refusal, or the family link's redirect. */
  fun check(req: Request): Response? {
    if (!req.loopback) return null
    val current = key.value
    req.query["key"]?.let { given ->
      if (current == null || !same(given, current)) return closed(req)
      // keep the key out of the address bar: a fresh load of the page, now with the cookie
      return Response.Body(
        "text/plain", ByteArray(0), "303 See Other",
        mapOf("Location" to "/", "Set-Cookie" to cookie(req, current), "Cache-Control" to "no-store"),
      )
    }
    if (current != null && cookiesOf(req).any { same(it, current) }) return null
    if (req.path in OPEN_FILES || req.path.startsWith("/fonts/")) return null
    return closed(req)
  }

  /**
   * The cookie again for an opened page, so it doesn't run out (browsers keep a cookie at most
   * about 400 days); empty when not needed.
   */
  fun renewal(req: Request): Map<String, String> {
    val current = key.value ?: return emptyMap()
    if (!req.loopback || req.path != "/") return emptyMap()
    return mapOf("Set-Cookie" to cookie(req, current))
  }

  /** The page asks for the private page; everything else gets a short refusal the page's script reloads on. */
  private fun closed(req: Request): Response {
    val page = assets.get(PRIVATE_PAGE)
    return if ((req.path == "/" || req.path == "/index.html") && page != null) {
      Response.Body(page.type, page.bytes, UNAUTHORIZED, mapOf("Cache-Control" to "no-store"))
    } else {
      Response.Body("application/json", """{"ok":false,"private":true}""".toByteArray(), UNAUTHORIZED)
    }
  }

  private fun cookie(req: Request, key: String): String {
    // Secure only over HTTPS (the domain); a plain-http tailnet address couldn't keep it
    val secure = req.headers["x-forwarded-proto"].equals("https", ignoreCase = true)
    return "$COOKIE=$key; Max-Age=$MAX_AGE_S; Path=/; HttpOnly; SameSite=Lax" + if (secure) "; Secure" else ""
  }

  /** Every family cookie sent: a browser can hold an old one beside the new (say from http and https). */
  private fun cookiesOf(req: Request): List<String> =
    req.headers["cookie"].orEmpty().split(';').map { it.trim() }.filter { it.startsWith("$COOKIE=") }.map { it.substringAfter('=') }

  /** Compares in constant time, so the answer's timing doesn't give the key away. */
  private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

  private companion object {
    const val COOKIE = "family"
    const val MAX_AGE_S = 400L * 24 * 60 * 60
    const val UNAUTHORIZED = "401 Unauthorized"
    const val PRIVATE_PAGE = "/private.html"
    /** Files that say nothing about the radio, which the private page and the home-screen icon need without the cookie. */
    val OPEN_FILES = setOf("/app.css", "/app.js", "/dial.js", "/manifest.json", "/icon.png", PRIVATE_PAGE)
  }
}
