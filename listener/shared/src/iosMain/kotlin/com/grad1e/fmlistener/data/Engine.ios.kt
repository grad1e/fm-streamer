package com.grad1e.fmlistener.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin

/** NSURLSession would keep and send cookies by itself; the app sends the session cookie by hand. */
internal actual fun platformClient(block: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(Darwin) {
  engine {
    configureSession {
      setHTTPCookieStorage(null)
      setHTTPShouldSetCookies(false)
    }
  }
  block()
}
