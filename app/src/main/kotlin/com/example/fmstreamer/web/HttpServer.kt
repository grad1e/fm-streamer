package com.example.fmstreamer.web

import android.util.Log
import com.example.fmstreamer.closeOnCancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A parsed request: the request line, the headers (names lower-cased), a POST's small body and who
 * sent it. [client] is the sender's IP address; [loopback] is true when it came from this phone
 * (such as the in-app Tailscale node).
 */
class Request(
  val method: String,
  val path: String,
  val query: Map<String, String>,
  val headers: Map<String, String> = emptyMap(),
  val client: String = "",
  val loopback: Boolean = false,
  /** A POST's body (at most [HttpServer.MAX_BODY_BYTES]); empty otherwise. */
  val body: ByteArray = ByteArray(0),
) {
  /** The body as an HTML form (`a=1&b=2`, UTF-8). */
  fun form(): Map<String, String> = decodeForm(String(body, Charsets.UTF_8))
}

/**
 * The sender's IP. Requests from the internet come through the in-app Tailscale node on 127.0.0.1;
 * for those, the address the reverse proxy forwards: the last X-Forwarded-For entry, the one the
 * proxy added. Earlier entries come from the client and could say anything.
 */
fun Request.clientAddress(): String {
  val direct = client.removePrefix("::ffff:")
  val forwarded = headers["x-forwarded-for"]?.substringAfterLast(',')?.trim()?.takeIf { it.isNotEmpty() }
  return if (forwarded != null && loopback) forwarded else direct
}

/** `a=1&b=x%20y` as a map; pairs without `=` are skipped. */
fun decodeForm(text: String): Map<String, String> = text.split('&').filter { '=' in it }.associate {
  URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
}

sealed interface Response {
  class Body(
    val type: String,
    val bytes: ByteArray,
    val status: String = "200 OK",
    /** Extra headers, such as Content-Range. */
    val headers: Map<String, String> = emptyMap(),
  ) : Response
  /** A long-running response (the audio stream), written until the listener goes away. */
  class Stream(val type: String, val write: suspend (OutputStream) -> Unit) : Response

  companion object {
    fun json(text: String) = Body("application/json", text.toByteArray())
    val notFound = Body("text/plain", "not found".toByteArray(), "404 Not Found")
  }
}

/**
 * A small HTTP/1.0 server: one coroutine per connection, each request answered by [route] and the
 * connection closed. Enough for a handful of listeners on a LAN, with no dependencies. It listens
 * only on [addresses] (not on every network the phone has).
 */
class HttpServer(
  private val port: Int,
  private val addresses: List<InetAddress>,
  private val route: suspend (Request) -> Response,
) {

  /** Serves until cancelled; cancelling closes the listening sockets and every connection. */
  suspend fun serve() = withContext(Dispatchers.IO) {
    val servers = mutableListOf<ServerSocket>()
    try {
      addresses.forEach { address ->
        servers += ServerSocket().apply {
          reuseAddress = true // a restart (port or address change) can bind again at once
          bind(InetSocketAddress(address, port))
        }
      }
    } catch (e: IOException) {
      servers.forEach { runCatching { it.close() } } // don't keep the port on the addresses that worked
      throw e
    }
    Log.i(TAG, "listening on ${addresses.joinToString { it.hostAddress ?: "?" }} port $port")
    coroutineScope {
      servers.forEach { server ->
        launch {
          closeOnCancel(server) {
            coroutineScope {
              while (true) {
                val client = try {
                  server.accept()
                } catch (e: IOException) {
                  break // closed: we're being cancelled
                }
                launch { handle(client) }
              }
            }
          }
        }
      }
    }
  }

  private suspend fun handle(socket: Socket) {
    try {
      closeOnCancel(socket) {
        val request = parse(socket) ?: return@closeOnCancel
        val out = socket.getOutputStream()
        when (val response = route(request)) {
          is Response.Body -> {
            out.write(header(response.status, response.type, response.bytes.size, response.headers))
            out.write(response.bytes)
            out.flush()
          }
          is Response.Stream -> {
            out.write("HTTP/1.0 200 OK\r\nContent-Type: ${response.type}\r\nCache-Control: no-cache\r\n\r\n".toByteArray())
            response.write(out)
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      // the listener went away
    } catch (e: Exception) {
      Log.w(TAG, "request failed", e)
    } finally {
      runCatching { socket.close() }
    }
  }

  /**
   * Reads the request line and headers, at most [MAX_HEAD_BYTES] in all and [MAX_HEADERS] lines,
   * then a POST's body of at most [MAX_BODY_BYTES], within [READ_TIMEOUT_MS]: a client sending an
   * endless line, a big body or trickling bytes is dropped instead of filling memory or holding a
   * connection forever.
   */
  private fun parse(socket: Socket): Request? {
    socket.soTimeout = READ_TIMEOUT_MS // reads only; the audio stream only writes
    val input = socket.getInputStream().buffered()
    var budget = MAX_HEAD_BYTES
    fun readLine(): String? {
      val line = StringBuilder()
      while (true) {
        val b = input.read()
        if (b == -1) return if (line.isEmpty()) null else line.toString()
        if (--budget < 0) throw IOException("request head too large")
        if (b == '\n'.code) return line.toString().removeSuffix("\r")
        line.append(b.toChar()) // header bytes are ASCII; anything else is only ever shown as text
      }
    }
    val requestLine = readLine() ?: return null
    val headers = mutableMapOf<String, String>()
    for (i in 0 until MAX_HEADERS) {
      val line = readLine()
      if (line.isNullOrEmpty()) break
      val colon = line.indexOf(':')
      if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    val parts = requestLine.split(" ")
    val method = parts.getOrElse(0) { "GET" }
    val length = headers["content-length"]?.toIntOrNull() ?: 0
    if (length < 0 || length > MAX_BODY_BYTES) throw IOException("request body too large")
    val body = if (method == "POST" && length > 0) ByteArray(length).also { buf ->
      var read = 0
      while (read < length) {
        val n = input.read(buf, read, length - read)
        if (n < 0) throw IOException("request body cut short")
        read += n
      }
    } else ByteArray(0)
    val target = parts.getOrElse(1) { "/" }
    val client = socket.inetAddress?.hostAddress.orEmpty()
    val loopback = socket.inetAddress?.isLoopbackAddress == true
    return Request(method, target.substringBefore('?'), decodeForm(target.substringAfter('?', "")), headers, client, loopback, body)
  }

  private fun header(status: String, type: String, length: Int, extra: Map<String, String>) =
    ("HTTP/1.0 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\n" +
      extra.entries.joinToString("") { (k, v) -> "$k: $v\r\n" } +
      (if (extra.keys.any { it.equals("Cache-Control", true) }) "" else "Cache-Control: no-cache\r\n") +
      "Connection: close\r\n\r\n").toByteArray()

  companion object {
    /** Enough for the sign-in form; nothing else sends a body. */
    const val MAX_BODY_BYTES = 2048
    private const val TAG = "HttpServer"
    private const val MAX_HEADERS = 64
    private const val MAX_HEAD_BYTES = 16 * 1024
    private const val READ_TIMEOUT_MS = 10_000
  }
}
