package com.example.fmstreamer.web

import com.example.fmstreamer.data.EventLog
import com.example.fmstreamer.data.SignedIn
import com.example.fmstreamer.data.Users
import kotlinx.coroutines.delay

/**
 * Keeps the page private on the internet. Requests from the internet reach the web server through
 * the in-app Tailscale node, on 127.0.0.1 ([Request.loopback]); those need a signed-in phone.
 * Requests on the home Wi-Fi come straight to the phone's Wi-Fi address and need no sign-in.
 *
 * Signing in (`POST /login`, name and password in the body, never in the address) leaves a random
 * session token in a cookie, which the browser then sends with every request: the page, the audio,
 * station changes. Wrong tries are limited ([SignInLimit]).
 */
class SignInGate(private val users: Users, private val assets: WebAssets, private val log: EventLog) {

  /** What to do with a request. */
  sealed interface Verdict {
    /** Answer it with this: the sign-in page, a refusal, or a sign-in's result. */
    class Answer(val response: Response) : Verdict

    /** Let it through. [who]: the signed-in person (null on the home Wi-Fi and for open files); [token]: their cookie. */
    class Through(val who: SignedIn? = null, val token: String? = null) : Verdict
  }

  private val limit = SignInLimit()

  suspend fun check(req: Request): Verdict {
    if (!req.loopback) return Verdict.Through()
    if (req.path == "/login") return Verdict.Answer(if (req.method == "POST") signIn(req) else Response.notFound)
    for (token in cookiesOf(req)) {
      val who = users.check(token) ?: continue
      if (req.path == "/") users.seen(who.session)
      return Verdict.Through(who, token)
    }
    if (req.path in OPEN_FILES || req.path.startsWith("/fonts/")) return Verdict.Through()
    return Verdict.Answer(closed(req))
  }

  /**
   * The cookie again for an opened page, so it doesn't run out (browsers keep a cookie at most
   * about 400 days); empty when not needed.
   */
  fun renewal(req: Request, through: Verdict.Through): Map<String, String> {
    val token = through.token ?: return emptyMap()
    if (!req.loopback || req.path != "/") return emptyMap()
    return mapOf("Set-Cookie" to cookie(req, token))
  }

  private suspend fun signIn(req: Request): Response {
    val address = req.clientAddress()
    when (val start = limit.start(address)) {
      is SignInLimit.Start.Wait -> {
        if (start.justReached) {
          log.add(if (start.everyone) "Too many wrong sign-ins from the internet; sign-in paused for everyone for 15 minutes" else "Sign-in paused for 15 minutes for $address after too many wrong tries")
        }
        return json("""{"ok":false,"wait":${start.minutes}}""", TOO_MANY)
      }
      SignInLimit.Start.Go -> Unit
    }
    val form = req.form()
    val device = deviceName(req.headers["user-agent"])
    val done = users.signIn(form["name"].orEmpty(), form["password"].orEmpty(), device)
    if (done == null) {
      // Address and device only: never what was typed (people sometimes type a password into the
      // username box). The limit above caps these lines at about 50 every 15 minutes.
      log.add("Wrong username or password from $address ($device)")
      delay(FAIL_DELAY_MS) // the try is already counted; this only slows a guesser further
      return json("""{"ok":false}""", UNAUTHORIZED)
    }
    limit.succeeded(address)
    return Response.Body(
      "application/json", """{"ok":true}""".toByteArray(), "200 OK",
      mapOf("Set-Cookie" to cookie(req, done.token), "Cache-Control" to "no-store"),
    )
  }

  /** The page asks for the sign-in page; everything else gets a short refusal the page's script reloads on. */
  private fun closed(req: Request): Response {
    val page = assets.get(SIGN_IN_PAGE)
    return if ((req.path == "/" || req.path == "/index.html") && page != null) {
      Response.Body(page.type, page.bytes, UNAUTHORIZED, mapOf("Cache-Control" to "no-store"))
    } else {
      json("""{"ok":false,"private":true}""", UNAUTHORIZED)
    }
  }

  private fun json(text: String, status: String) =
    Response.Body("application/json", text.toByteArray(), status, mapOf("Cache-Control" to "no-store"))

  private fun cookie(req: Request, token: String): String {
    // Secure only over HTTPS (the domain); a plain-http tailnet address couldn't keep it
    val secure = req.headers["x-forwarded-proto"].equals("https", ignoreCase = true)
    return "$COOKIE=$token; Max-Age=${Users.SESSION_MS / 1000}; Path=/; HttpOnly; SameSite=Lax" + if (secure) "; Secure" else ""
  }

  /** Every session cookie sent: a browser can hold an old one beside the new (say from http and https). */
  private fun cookiesOf(req: Request): List<String> =
    req.headers["cookie"].orEmpty().split(';').map { it.trim() }.filter { it.startsWith("$COOKIE=") }.map { it.substringAfter('=') }

  private companion object {
    const val COOKIE = "session"
    const val UNAUTHORIZED = "401 Unauthorized"
    const val TOO_MANY = "429 Too Many Requests"
    const val SIGN_IN_PAGE = "/signin.html"
    const val FAIL_DELAY_MS = 1_000L
    /** Files that say nothing about the radio, which the sign-in page and the home-screen icon need without the cookie. */
    val OPEN_FILES = setOf("/app.css", "/app.js", "/dial.js", "/manifest.json", "/icon.png", SIGN_IN_PAGE, "/signin.js")
  }
}

/**
 * Limits wrong sign-in tries: [PER_ADDRESS] in [WINDOW_MS] from one address, and [EVERYONE] from
 * all addresses together (bots spread over many addresses). A try counts when it starts, so tries
 * sent all at once can't slip past; a right password clears its address. Phones already signed in
 * keep listening while sign-in is paused.
 */
class SignInLimit {
  sealed interface Start {
    data object Go : Start

    /** Paused for [minutes]; [everyone] when the overall limit was reached; [justReached] the first time it's refused, to log once. */
    data class Wait(val minutes: Long, val everyone: Boolean, val justReached: Boolean) : Start
  }

  private val byAddress = HashMap<String, ArrayDeque<Long>>()
  private val all = ArrayDeque<Long>()
  private var loggedAll = false
  private val loggedAddresses = HashSet<String>()

  @Synchronized fun start(address: String, now: Long = System.currentTimeMillis()): Start {
    forgetOld(now)
    val mine = byAddress[address]
    if (all.size >= EVERYONE) {
      val first = !loggedAll
      loggedAll = true
      return Start.Wait(minutesLeft(all.first(), now), everyone = true, justReached = first)
    }
    if (mine != null && mine.size >= PER_ADDRESS) {
      val first = loggedAddresses.add(address)
      return Start.Wait(minutesLeft(mine.first(), now), everyone = false, justReached = first)
    }
    if (byAddress.size >= MAX_ADDRESSES && mine == null) {
      // a flood from many addresses: treat it as the overall limit
      all.addLast(now)
      return Start.Wait(minutesLeft(now, now), everyone = true, justReached = false)
    }
    byAddress.getOrPut(address) { ArrayDeque() }.addLast(now)
    all.addLast(now)
    return Start.Go
  }

  /** A right password: its address starts afresh (the overall count stays). */
  @Synchronized fun succeeded(address: String) {
    byAddress.remove(address)
    loggedAddresses.remove(address)
  }

  private fun forgetOld(now: Long) {
    val cutoff = now - WINDOW_MS
    while (all.isNotEmpty() && all.first() < cutoff) all.removeFirst()
    if (all.size < EVERYONE) loggedAll = false
    val it = byAddress.entries.iterator()
    while (it.hasNext()) {
      val (address, tries) = it.next()
      while (tries.isNotEmpty() && tries.first() < cutoff) tries.removeFirst()
      if (tries.isEmpty()) {
        it.remove()
        loggedAddresses.remove(address)
      }
    }
  }

  private fun minutesLeft(oldest: Long, now: Long) = ((oldest + WINDOW_MS - now) / 60_000 + 1).coerceIn(1, WINDOW_MS / 60_000)

  private companion object {
    const val WINDOW_MS = 15 * 60 * 1000L
    const val PER_ADDRESS = 5
    const val EVERYONE = 50
    const val MAX_ADDRESSES = 1000
  }
}
