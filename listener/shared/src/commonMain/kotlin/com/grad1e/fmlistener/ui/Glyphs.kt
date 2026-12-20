package com.grad1e.fmlistener.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope

/** The few icons the board needs, drawn so no icon library is pulled in. */
enum class Glyph { Play, Stop, Previous, Next, More, Wifi, Mobile }

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, modifier: Modifier = Modifier) {
  Canvas(modifier) {
    when (glyph) {
      Glyph.Play -> triangle(color, 0.22f, 0.86f, pointRight = true)
      Glyph.Stop -> {
        val s = size.minDimension * 0.62f
        drawRoundRect(color, Offset((size.width - s) / 2, (size.height - s) / 2), Size(s, s), androidx.compose.ui.geometry.CornerRadius(s * 0.12f))
      }
      Glyph.Previous -> {
        bar(color, 0.14f)
        triangle(color, 0.24f, 0.86f, pointRight = false)
      }
      Glyph.Next -> {
        bar(color, 0.86f - 0.12f)
        triangle(color, 0.14f, 0.76f, pointRight = true)
      }
      Glyph.Wifi -> {
        // three arcs and a dot, fanning up from the bottom centre
        val c = Offset(size.width / 2, size.height * 0.86f)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(size.minDimension * 0.11f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        for (r in listOf(0.36f, 0.62f)) {
          val rr = size.minDimension * r
          drawArc(color, 225f, 90f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = stroke)
        }
        drawCircle(color, size.minDimension * 0.09f, c)
      }
      Glyph.Mobile -> {
        // four rising signal bars
        val w = size.width / 6.5f
        for (i in 0..3) {
          val h = size.height * (0.3f + i * 0.2f)
          drawRoundRect(color, Offset(w * 0.5f + i * w * 1.5f, size.height - h), Size(w, h), androidx.compose.ui.geometry.CornerRadius(w * 0.3f))
        }
      }
      Glyph.More -> {
        val r = size.minDimension * 0.09f
        for (i in -1..1) drawCircle(color, r, Offset(size.width / 2, size.height / 2 + i * r * 3.2f))
      }
    }
  }
}

private fun DrawScope.triangle(color: Color, from: Float, to: Float, pointRight: Boolean) {
  val w = size.width
  val h = size.height
  val path = Path().apply {
    if (pointRight) {
      moveTo(w * from, h * 0.12f)
      lineTo(w * to, h * 0.5f)
      lineTo(w * from, h * 0.88f)
    } else {
      moveTo(w * to, h * 0.12f)
      lineTo(w * from, h * 0.5f)
      lineTo(w * to, h * 0.88f)
    }
    close()
  }
  drawPath(path, color)
}

private fun DrawScope.bar(color: Color, x: Float) {
  drawRect(color, Offset(size.width * x, size.height * 0.14f), Size(size.width * 0.12f, size.height * 0.72f))
}

/** The radio phone's battery: an outline filled to [percent], with a bolt while charging. */
@Composable
fun BatteryIcon(percent: Int, charging: Boolean, color: Color, modifier: Modifier = Modifier) {
  Canvas(modifier) {
    val stroke = size.height * 0.1f
    val body = Size(size.width * 0.88f, size.height)
    drawRoundRect(
      color, Offset(stroke / 2, stroke / 2), Size(body.width - stroke, body.height - stroke),
      androidx.compose.ui.geometry.CornerRadius(size.height * 0.22f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
    )
    drawRect(color, Offset(body.width + size.width * 0.02f, size.height * 0.32f), Size(size.width * 0.08f, size.height * 0.36f))
    val inset = stroke * 2
    val full = body.width - inset * 2
    drawRect(
      color.copy(alpha = if (charging) 0.45f else 1f),
      Offset(inset, inset), Size(full * percent.coerceIn(0, 100) / 100f, body.height - inset * 2),
    )
    if (charging) {
      val w = body.width
      val h = size.height
      drawPath(
        Path().apply {
          moveTo(w * 0.56f, h * 0.08f)
          lineTo(w * 0.30f, h * 0.56f)
          lineTo(w * 0.48f, h * 0.56f)
          lineTo(w * 0.42f, h * 0.92f)
          lineTo(w * 0.70f, h * 0.42f)
          lineTo(w * 0.52f, h * 0.42f)
          close()
        },
        color,
      )
    }
  }
}
