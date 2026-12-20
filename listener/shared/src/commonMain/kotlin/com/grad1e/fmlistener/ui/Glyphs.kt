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
enum class Glyph { Play, Stop, Previous, Next, More }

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
