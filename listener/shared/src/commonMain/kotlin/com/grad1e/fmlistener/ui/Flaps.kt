package com.grad1e.fmlistener.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The frequency on split-flap tiles, like "91.9". Each tile flips when its digit changes. */
@Composable
fun Flaps(frequency: String?, tileHeight: Dp, modifier: Modifier = Modifier, ink: Color = Board.ink) {
  // No frequency yet: blank tiles, not dashes.
  val text = frequency ?: "##.#"
  Row(
    modifier.semantics { contentDescription = frequency?.let { "$it megahertz" } ?: "No station" },
    horizontalArrangement = Arrangement.spacedBy(tileHeight * 0.06f),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    // Right-aligned, so 91.9 and 104.8 keep the decimal in the same place.
    text.padStart(5, ' ').forEach { ch ->
      when (ch) {
        ' ' -> Box(Modifier.width(0.dp))
        '.' -> Box(Modifier.size(tileHeight * 0.18f, tileHeight), contentAlignment = Alignment.BottomCenter) {
          Text(".", style = cond((tileHeight.value * 0.8f).toInt(), FontWeight.SemiBold, 0f, ink))
        }
        else -> Flap(ch, tileHeight, ink)
      }
    }
  }
}

private val flipEasing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f)

@Composable
private fun Flap(ch: Char, height: Dp, ink: Color) {
  val turn = remember { Animatable(0f) }
  var shown by remember { mutableStateOf(ch) }
  LaunchedEffect(ch) {
    if (ch == shown) return@LaunchedEffect
    turn.animateTo(-88f, tween(110, easing = flipEasing))
    shown = ch
    turn.snapTo(88f)
    turn.animateTo(0f, tween(150, easing = flipEasing))
  }
  Box(
    Modifier
      .size(height * 0.64f, height)
      .graphicsLayer {
        rotationX = turn.value
        cameraDistance = 14 * density
      }
      .clip(RoundedCornerShape(8.dp))
      .drawBehind {
        drawRect(Board.tileTop, size = Size(size.width, size.height / 2))
        drawRect(Board.tile, Offset(0f, size.height / 2), Size(size.width, size.height / 2))
        drawRect(Board.split, Offset(0f, size.height / 2 - 1.dp.toPx()), Size(size.width, 2.dp.toPx()))
      },
    contentAlignment = Alignment.Center,
  ) {
    if (shown != '#') Text(shown.toString(), style = cond((height.value * 0.8f).toInt(), FontWeight.SemiBold, 0f, ink))
  }
}
