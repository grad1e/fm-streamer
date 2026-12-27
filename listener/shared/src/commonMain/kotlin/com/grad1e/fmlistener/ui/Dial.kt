package com.grad1e.fmlistener.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private const val LOW = 875
private const val HIGH = 1080

/** "91.9" → 919 (tenths of a MHz). */
fun tenths(frequency: String?): Int? = frequency?.toDoubleOrNull()?.let { (it * 10).roundToInt() }

/** 919 → "91.9" */
fun mhz(tenths: Int): String = "${tenths / 10}.${tenths % 10}"

/**
 * The tuning strip, like the web page's: drag sideways and the scale moves under a fixed needle.
 * [onMove] follows the drag (only the display changes); [onSettle] tunes 600 ms after letting
 * go. A drag that stops within 0.3 MHz of a saved station lands on it.
 */
@Composable
fun Dial(
  value: Int?,
  saved: List<Int>,
  onMove: (Int?) -> Unit,
  onSettle: (Int) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val measurer = rememberTextMeasurer()
  var dragging by remember { mutableStateOf<Float?>(null) }
  var settleAt by remember { mutableStateOf<Int?>(null) }
  val current by rememberUpdatedState(value)
  val savedNow by rememberUpdatedState(saved)
  val shown: Float = dragging ?: (settleAt ?: value ?: 1000).toFloat()

  LaunchedEffect(settleAt) {
    val t = settleAt ?: return@LaunchedEffect
    delay(600)
    if (t != current) onSettle(t)
    settleAt = null
    onMove(null)
  }

  Canvas(
    modifier
      .fillMaxWidth()
      .height(76.dp)
      .semantics { contentDescription = "Tuning dial. Drag sideways to change the station." }
      .pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val perTenth = 5.dp.toPx()
        detectHorizontalDragGestures(
          onDragStart = { dragging = (settleAt ?: current ?: 1000).toFloat() },
          onHorizontalDrag = { change, dx ->
            change.consume()
            val d = ((dragging ?: 1000f) - dx / perTenth).coerceIn(LOW.toFloat(), HIGH.toFloat())
            dragging = d
            onMove(d.roundToInt())
          },
          onDragEnd = {
            val t = (dragging ?: return@detectHorizontalDragGestures).roundToInt()
            val snap = savedNow.minByOrNull { abs(it - t) }?.takeIf { abs(it - t) <= 3 } ?: t
            dragging = null
            settleAt = snap
            onMove(snap)
          },
          onDragCancel = {
            dragging = null
            onMove(null)
          },
        )
      },
  ) {
    val perTenth = 5.dp.toPx()
    val mid = size.width / 2
    drawRect(Board.strip)
    val first = (shown - mid / perTenth).toInt().coerceAtLeast(LOW)
    val last = (shown + mid / perTenth).toInt().coerceAtMost(HIGH) + 1
    val labelStyle = TextStyle(color = Board.dim, fontSize = 13.sp)
    for (t in first..last) {
      if (t > HIGH) break
      val x = mid + (t - shown) * perTenth
      if (x < 0 || x > size.width) continue
      val h = when {
        t % 10 == 0 -> 30.dp.toPx()
        t % 5 == 0 -> 20.dp.toPx()
        else -> 11.dp.toPx()
      }
      drawRect(if (t % 10 == 0) Board.muted else Board.dim.copy(alpha = 0.6f), Offset(x - 1, 8.dp.toPx()), Size(2f, h))
      if (t % 20 == 0) {
        val label = measurer.measure((t / 10).toString(), labelStyle)
        drawText(label, topLeft = Offset(x - label.size.width / 2, size.height - label.size.height - 6.dp.toPx()))
      }
    }
    for (s in saved) {
      val x = mid + (s - shown) * perTenth
      if (x in 0f..size.width) drawCircle(Board.brand, 3.5.dp.toPx(), Offset(x, 44.dp.toPx()))
    }
    // fade the ends into the board
    val fade = size.width * 0.16f
    drawRect(Brush.horizontalGradient(listOf(Board.strip, Color.Transparent), 0f, fade), size = Size(fade, size.height))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Board.strip), size.width - fade, size.width), Offset(size.width - fade, 0f), Size(fade, size.height))
    // the needle
    // The needle stops above the MHz labels so it never covers one.
    drawRect(Board.ink, Offset(mid - 1.5.dp.toPx(), 2.dp.toPx()), Size(3.dp.toPx(), 48.dp.toPx()))
  }
}
