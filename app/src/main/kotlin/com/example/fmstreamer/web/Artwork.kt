package com.example.fmstreamer.web

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

/**
 * The web page's pictures, drawn on the phone as PNG: the lock-screen artwork (the playing
 * frequency on split-flap tiles over the station name, like the page) and the home-screen icon
 * ("FM" on two tiles). iPhones show an SVG on the lock screen blurry, hence PNG. The last few are
 * kept, since the page asks again every time the station changes.
 */
class Artwork {
  private val cache = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>) = size > MAX_KEPT
  }

  /** The artwork for frequency [f] and station [name]: [size] px square (clamped). */
  @Synchronized fun station(f: String, name: String?, size: Int): ByteArray =
    cache.getOrPut("s|$f|$name|$size") { draw(size.coerceIn(MIN_SIZE, MAX_SIZE), f, name) }

  /** The page's icon: "FM" on two tiles, [size] px square (clamped). */
  @Synchronized fun icon(size: Int): ByteArray =
    cache.getOrPut("i|$size") { draw(size.coerceIn(MIN_SIZE, MAX_SIZE), "FM", null) }

  private fun draw(size: Int, flaps: String, name: String?): ByteArray {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(BOARD)
    val s = size / 512f
    val face = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textAlign = Paint.Align.CENTER }

    // the flap row: one tile per character, a narrow one for the dot
    val gap = 10 * s
    val widths = flaps.map { if (it == '.') 34 * s else 0f }
    val wide = (size - 64 * s - gap * (flaps.length - 1) - widths.sum()) / flaps.count { it != '.' }
    val tileW = wide.coerceAtMost(if (name == null) 190 * s else 132 * s)
    val tileH = tileW * 1.5f
    val rowW = flaps.sumOf { (if (it == '.') 34 * s else tileW).toDouble() }.toFloat() + gap * (flaps.length - 1)
    val top = if (name == null) (size - tileH) / 2 else size * 0.2f
    var x = (size - rowW) / 2
    paint.textSize = tileH * 0.78f
    for (ch in flaps) {
      val w = if (ch == '.') 34 * s else tileW
      val r = RectF(x, top, x + w, top + tileH)
      if (ch != '.') {
        paint.color = TILE
        c.drawRoundRect(r, 10 * s, 10 * s, paint)
      }
      paint.color = LETTER
      val baseline = r.centerY() - (paint.descent() + paint.ascent()) / 2
      c.drawText(ch.toString(), r.centerX(), baseline, paint)
      if (ch != '.') { // the split between the top and bottom flap
        paint.color = BOARD
        c.drawRect(r.left, r.centerY() - 1.5f * s, r.right, r.centerY() + 1.5f * s, paint)
      }
      x += w + gap
    }

    // the station name under the flaps, in the board's amber, shrunk to fit
    if (!name.isNullOrBlank()) {
      val label = name.uppercase()
      paint.color = AMBER
      paint.textSize = 76 * s
      val room = size - 72 * s
      val measured = paint.measureText(label)
      if (measured > room) paint.textSize *= room / measured
      c.drawText(label, size / 2f, top + tileH + 110 * s, paint)
    }

    return ByteArrayOutputStream().use { out ->
      bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
      bmp.recycle()
      out.toByteArray()
    }
  }

  private companion object {
    const val MAX_KEPT = 12
    const val MIN_SIZE = 96
    const val MAX_SIZE = 1024
    const val BOARD = 0xFF111111.toInt()
    const val TILE = 0xFF262626.toInt()
    const val LETTER = 0xFFF5F5F0.toInt()
    const val AMBER = 0xFFF5A300.toInt()
  }
}
