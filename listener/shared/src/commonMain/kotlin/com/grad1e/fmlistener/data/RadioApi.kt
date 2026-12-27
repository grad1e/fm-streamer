package com.grad1e.fmlistener.data

import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What the radio phone's `GET /status` says. Only the fields the app uses. */
@Serializable
data class Status(
  val ok: Boolean = false,
  val live: Boolean = false,
  val radioOn: Boolean = false,
  val radioWanted: Boolean = true,
  val antenna: Boolean = true,
  val listeners: Int = 0,
  val network: String? = null,
  val battery: Battery? = null,
  val frequency: String? = null,
  val station: String? = null,
  val song: String? = null,
  val stations: List<Station> = emptyList(),
  /** Null while the radio is off, and from a radio app too old to send it. */
  val details: Details? = null,
)

/** Technical details of the playing station. */
@Serializable
data class Details(
  val broadcastName: String? = null,
  /** Sound level in dB; 0 is the loudest possible. */
  val levelDb: Int? = null,
  /** How strongly the radio phone receives the station, in dBm; null if it doesn't say. */
  val signalDbm: Int? = null,
  val codec: String? = null,
  val kbps: Int? = null,
  val sampleRate: Int? = null,
  val channels: Int? = null,
)

@Serializable
data class Battery(val percent: Int = 0, val charging: Boolean = false)

@Serializable
data class Station(val f: String, val name: String? = null)

sealed interface Reach {
  data object Open : Reach
  data object NeedsSignIn : Reach
  data object Unreachable : Reach
}

sealed interface SignIn {
  data object Done : SignIn
  data object Wrong : SignIn
  data class Wait(val minutes: Int) : SignIn
  data object Failed : SignIn
}

/** Thrown when the radio asks to sign in again (the session was removed or ran out). */
class SignedOut : Exception("signed out")

/**
 * The radio phone's HTTP API (see docs/ARCHITECTURE.md, "HTTP API"). The session cookie is kept
 * in [session] and sent by hand, so the same value can go to the audio player.
 */
class RadioApi(private val session: Session, userAgent: String) {
  private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

  private val client = platformClient {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
      connectTimeoutMillis = 8_000
      requestTimeoutMillis = 15_000
    }
    defaultRequest { header(HttpHeaders.UserAgent, userAgent) }
  }

  /** Can [base] be used as it is, or does it want a sign-in first? */
  suspend fun reach(base: String): Reach = try {
    val r = client.get("$base/status") { cookie() }
    when (r.status.value) {
      200 -> if (looksLikeStatus(r)) Reach.Open else Reach.Unreachable
      401 -> Reach.NeedsSignIn
      else -> Reach.Unreachable
    }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    Reach.Unreachable
  }

  suspend fun signIn(base: String, name: String, password: String): SignIn = try {
    val r = client.submitForm(
      "$base/login",
      parameters {
        append("name", name)
        append("password", password)
      },
    )
    when (r.status.value) {
      200 -> if (keepCookie(r)) SignIn.Done else SignIn.Failed
      401 -> SignIn.Wrong
      429 -> SignIn.Wait(
        runCatching { json.parseToJsonElement(r.bodyAsText()).jsonObject["wait"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: 15,
      )
      else -> SignIn.Failed
    }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    SignIn.Failed
  }

  /** The radio's state, or null when it can't be reached. Throws [SignedOut]. */
  suspend fun status(): Status? = request {
    val r = client.get("${session.base()}/status") { cookie() }
    if (r.status.value == 401) throw SignedOut()
    if (r.status.value != 200) return@request null
    keepCookie(r)
    json.decodeFromString(Status.serializer(), r.bodyAsText())
  }

  /** POST a command such as `/radio/on` or `/tune?f=91.9`. Null when it didn't get through. */
  suspend fun command(path: String): Answer? = request {
    val r = client.post("${session.base()}$path") { cookie() }
    if (r.status.value == 401) throw SignedOut()
    if (r.status.value != 200) return@request null
    val o = json.parseToJsonElement(r.bodyAsText()).jsonObject
    Answer(
      ok = o["ok"]?.jsonPrimitive?.booleanOrNull ?: false,
      mark = o["mark"]?.jsonPrimitive?.longOrNull,
      others = o["others"]?.jsonPrimitive?.intOrNull ?: 0,
    )
  }

  data class Answer(val ok: Boolean, val mark: Long?, val others: Int)

  private suspend fun <T> request(block: suspend () -> T?): T? = try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: SignedOut) {
    throw e
  } catch (_: Exception) {
    null
  }

  private fun io.ktor.client.request.HttpRequestBuilder.cookie() {
    session.cookie()?.let { header(HttpHeaders.Cookie, "$COOKIE=$it") }
  }

  /** Keeps a fresh `session` cookie from the answer. True if there was one. */
  private fun keepCookie(r: HttpResponse): Boolean {
    val value = r.headers.getAll(HttpHeaders.SetCookie).orEmpty()
      .flatMap { it.split(", ") }
      .map { it.substringBefore(';').trim() }
      .firstOrNull { it.startsWith("$COOKIE=") }
      ?.substringAfter('=')
      ?.takeIf { it.isNotEmpty() }
      ?: return false
    session.saveCookie(value)
    return true
  }

  private suspend fun looksLikeStatus(r: HttpResponse): Boolean =
    runCatching { json.parseToJsonElement(r.bodyAsText()).jsonObject.containsKey("stations") }.getOrDefault(false)

  companion object {
    const val COOKIE = "session"
  }
}
