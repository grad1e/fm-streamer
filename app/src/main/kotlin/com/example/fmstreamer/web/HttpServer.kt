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
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A parsed request: the request line, the headers (names lower-cased) and who sent it. No body.
 * [client] is the sender's IP address.
 */
data class Request(
  val method: String,
  val path: String,
  val query: Map<String, String>,
  val headers: Map<String, String> = emptyMap(),
  val client: String = "",
)

sealed interface Response {
  class Body(val type: String, val bytes: ByteArray, val status: String = "200 OK") : Response
  /** A long-running response (the audio stream), written until the listener goes away. */
  class Stream(val type: String, val write: suspend (OutputStream) -> Unit) : Response

  companion object {
    fun json(text: String) = Body("application/json", text.toByteArray())
    val notFound = Body("text/plain", "not found".toByteArray(), "404 Not Found")
  }
}

/**
 * A small HTTP/1.0 server: one coroutine per connection, each request answered by [route] and the
 * connection closed. Enough for a handful of listeners on a LAN, with no dependencies.
 */
class HttpServer(private val port: Int, private val route: suspend (Request) -> Response) {

  /** Serves until cancelled; cancelling closes the listening socket and every connection. */
  suspend fun serve() = withContext(Dispatchers.IO) {
    val server = ServerSocket(port)
    Log.i(TAG, "listening on $port")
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

  private suspend fun handle(socket: Socket) {
    try {
      closeOnCancel(socket) {
        val request = parse(socket) ?: return@closeOnCancel
        val out = socket.getOutputStream()
        when (val response = route(request)) {
          is Response.Body -> {
            out.write(header(response.status, response.type, response.bytes.size))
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

  private fun parse(socket: Socket): Request? {
    val reader = socket.getInputStream().bufferedReader()
    val requestLine = reader.readLine() ?: return null
    val headers = mutableMapOf<String, String>()
    while (true) {
      val line = reader.readLine()
      if (line.isNullOrEmpty() || headers.size >= MAX_HEADERS) break
      val colon = line.indexOf(':')
      if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    val parts = requestLine.split(" ")
    val target = parts.getOrElse(1) { "/" }
    val query = target.substringAfter('?', "").split('&').filter { '=' in it }.associate {
      URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }
    val client = socket.inetAddress?.hostAddress.orEmpty()
    return Request(parts.getOrElse(0) { "GET" }, target.substringBefore('?'), query, headers, client)
  }

  private fun header(status: String, type: String, length: Int) =
    ("HTTP/1.0 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\n" +
      "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray()

  private companion object {
    const val TAG = "HttpServer"
    const val MAX_HEADERS = 64
  }
}
