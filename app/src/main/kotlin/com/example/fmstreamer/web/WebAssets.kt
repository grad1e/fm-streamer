package com.example.fmstreamer.web

import android.content.res.AssetManager

/** The listening page's files, from `assets/web/`, read once. */
class WebAssets(private val assets: AssetManager) {
  private val cache = HashMap<String, Response.Body?>()

  /** The file for a request [path] ("/" is index.html); null if there's no such file. */
  @Synchronized fun get(path: String): Response.Body? {
    val name = if (path == "/") "index.html" else path.removePrefix("/")
    if (name.contains("..") || name.isEmpty()) return null
    return cache.getOrPut(name) {
      runCatching { assets.open("$DIR/$name").use { it.readBytes() } }.getOrNull()
        ?.let { Response.Body(typeOf(name), it) }
    }
  }

  private fun typeOf(name: String) = when (name.substringAfterLast('.')) {
    "html" -> "text/html; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "js" -> "text/javascript; charset=utf-8"
    "json" -> "application/manifest+json"
    "svg" -> "image/svg+xml"
    "woff2" -> "font/woff2"
    "png" -> "image/png"
    else -> "application/octet-stream"
  }

  private companion object {
    const val DIR = "web"
  }
}
