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
 * A parsed request: the request line, the headers (names lower-cased) and who sent it. No body.
 * [client] is the sender's IP address; [loopback] is true when it came from this phone (such as a
 * proxy like Tailscale Serve running on it).
 */
data class Request(
  val method: String,
  val path: String,
  val query: Map<String, String>,
  val headers: Map<String, String> = emptyMap(),
  val client: String = "",
  val loopback: Boolean = false,
)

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
   * within [READ_TIMEOUT_MS]: a client sending an endless line or trickling bytes is dropped
   * instead of filling memory or holding a connection forever.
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
    repeat(MAX_HEADERS) {
      val line = readLine()
      if (line.isNullOrEmpty()) return finish(requestLine, headers, socket)
      val colon = line.indexOf(':')
      if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    return finish(requestLine, headers, socket)
  }

  private fun finish(requestLine: String, headers: Map<String, String>, socket: Socket): Request {
    val parts = requestLine.split(" ")
    val target = parts.getOrElse(1) { "/" }
    val query = target.substringAfter('?', "").split('&').filter { '=' in it }.associate {
      URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }
    val client = socket.inetAddress?.hostAddress.orEmpty()
    val loopback = socket.inetAddress?.isLoopbackAddress == true
    return Request(parts.getOrElse(0) { "GET" }, target.substringBefore('?'), query, headers, client, loopback)
  }

  private fun header(status: String, type: String, length: Int, extra: Map<String, String>) =
    ("HTTP/1.0 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\n" +
      extra.entries.joinToString("") { (k, v) -> "$k: $v\r\n" } +
      (if (extra.keys.any { it.equals("Cache-Control", true) }) "" else "Cache-Control: no-cache\r\n") +
      "Connection: close\r\n\r\n").toByteArray()

  private companion object {
    const val TAG = "HttpServer"
    const val MAX_HEADERS = 64
    const val MAX_HEAD_BYTES = 16 * 1024
    const val READ_TIMEOUT_MS = 10_000
  }
}
