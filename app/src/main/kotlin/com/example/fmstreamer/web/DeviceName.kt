package com.example.fmstreamer.web

/**
 * A short, readable name for a listener's device from its User-Agent header, such as
 * "Android · Chrome", "Android 14 · moto g04s · Firefox", "iPhone · Safari" or "Windows · Edge".
 *
 * The listener app (in `listener/`) says "FM Listener app", shown as "App": "iPhone · App".
 *
 * Chrome on Android hides the phone model and Android version (it always sends "Android 10; K"),
 * so those only show for browsers that still send them.
 */
fun deviceName(userAgent: String?): String {
  val ua = userAgent?.takeIf { it.isNotBlank() } ?: return "Unknown device"
  val android = ANDROID.find(ua)
  val system = when {
    android != null -> {
      val model = android.groupValues[2].substringBefore(" Build/").trim()
      if (model == "K") "Android" // Chrome's reduced User-Agent: "Android 10; K" whatever the real phone
      else listOfNotNull("Android ${android.groupValues[1]}".trim(), model.takeIf { it.isNotEmpty() && it != "Mobile" })
        .joinToString(" · ")
    }
    "iPhone" in ua -> "iPhone"
    "iPad" in ua -> "iPad"
    "CrOS" in ua -> "Chromebook"
    "Windows" in ua -> "Windows"
    "Macintosh" in ua -> "Mac" // iPads asking for desktop pages say this too
    "Linux" in ua -> "Linux"
    else -> null
  }
  val browser = when {
    "FM Listener app" in ua -> "App"
    "Edg" in ua -> "Edge"
    "SamsungBrowser" in ua -> "Samsung Internet"
    "OPR/" in ua || "Opera" in ua -> "Opera"
    "Firefox/" in ua || "FxiOS" in ua -> "Firefox"
    "CriOS" in ua || "Chrome/" in ua -> "Chrome"
    "Safari/" in ua -> "Safari"
    "VLC" in ua -> "VLC"
    else -> null
  }
  return listOfNotNull(system, browser).joinToString(" · ").ifEmpty { ua.take(40) }
}

private val ANDROID = Regex("""Android ?([\d.]*);? ?([^;)]*)""")
