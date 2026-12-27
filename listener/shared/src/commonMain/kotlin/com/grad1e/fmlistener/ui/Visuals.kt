package com.grad1e.fmlistener.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.grad1e.fmlistener.audio.SoundFrame
import com.grad1e.fmlistener.audio.SoundTools
import com.grad1e.fmlistener.data.PlayState
import com.grad1e.fmlistener.data.Visual
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The moving levels behind every visual on screen: rises fast, falls gently, holds peaks.
 * It reads the sound only while a [LiveVisual] is shown, the app is open and the radio plays.
 */
@Stable
class LiveMotion(private val sound: SoundTools) {
  internal val bands = FloatArray(SoundFrame.BANDS)
  internal val bandPeaks = FloatArray(SoundFrame.BANDS)
  private val bandHold = FloatArray(SoundFrame.BANDS)

  /** Left and right, as a share of the scale's width: the needles, the strips and the strips' peaks. */
  internal val needles = FloatArray(2)
  internal val strips = FloatArray(2)
  internal val stripPeaks = FloatArray(2)
  private val stripHold = FloatArray(2)

  /** Changes with every new picture; the visuals read it only while drawing. */
  internal var tick by mutableIntStateOf(0)
    private set

  /** Visuals on screen now. */
  internal var shown by mutableIntStateOf(0)

  /** The phone has animations turned off, so nothing moves. */
  var still by mutableStateOf(false)
    private set

  private val frame = SoundFrame()

  internal suspend fun run() {
    still = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
    if (still) return
    sound.watching = true
    try {
      var last = withFrameNanos { it }
      while (true) {
        withFrameNanos { now ->
          step(min(0.1f, (now - last) / 1e9f))
          last = now
        }
      }
    } finally {
      sound.watching = false
      bands.fill(0f)
      bandPeaks.fill(0f)
      needles.fill(0f)
      strips.fill(0f)
      stripPeaks.fill(0f)
      tick++
    }
  }

  private fun step(dt: Float) {
    val live = sound.read(frame)
    for (i in bands.indices) {
      val v = if (live) frame.bands[i] else 0f
      bands[i] = if (v > bands[i]) bands[i] + (v - bands[i]) * min(1f, dt * 28) else max(v, bands[i] - dt * 1.5f)
      hold(bandPeaks, bandHold, i, bands[i], dt, seconds = 0.5f, fall = 0.32f)
    }
    for (c in 0..1) {
      val db = (if (!live) SoundFrame.FLOOR_DB else if (c == 0) frame.left else frame.right) - ZERO_DB
      needles[c] += (at(NEEDLE_SCALE, db) - needles[c]) * min(1f, dt * 7)
      strips[c] = max(at(STRIP_SCALE, db), strips[c] - dt * 1.3f)
      hold(stripPeaks, stripHold, c, strips[c], dt, seconds = 1.2f, fall = 0.5f)
    }
    tick++
  }

  private fun hold(peaks: FloatArray, left: FloatArray, i: Int, v: Float, dt: Float, seconds: Float, fall: Float) {
    if (v >= peaks[i]) {
      peaks[i] = v
      left[i] = seconds
    } else {
      left[i] -= dt
      if (left[i] < 0) peaks[i] = max(v, peaks[i] - dt * fall)
    }
  }
}

/** One [LiveMotion] for the whole board, running only when needed. Null when the sound can't be read. */
@Composable
fun rememberLiveMotion(sound: SoundTools?, play: PlayState): LiveMotion? {
  if (sound == null) return null
  val motion = remember(sound) { LiveMotion(sound) }
  var open by remember { mutableStateOf(false) }
  LifecycleStartEffect(motion) {
    open = true
    onStopOrDispose { open = false }
  }
  val run = open && play == PlayState.Playing && motion.shown > 0
  LaunchedEffect(motion, run) { if (run) motion.run() }
  return motion
}

val Visual.label: String
  get() = when (this) {
    Visual.Off -> "Off"
    Visual.Bars -> "LED bars"
    Visual.Meters -> "Needle meters"
    Visual.Strips -> "Tape strips"
  }

private enum class Look { Off, Waiting, Live }

/** One dB mark: where it is on the scale (0 to 1) and what it says. */
private class Mark(val db: Float, val at: Float, val text: String)

/** What the meters call 0, in dB below the maximum. Levelled music sits a little under it. */
private const val ZERO_DB = -10f

private val NEEDLE_SCALE = listOf(Mark(-20f, 0f, "20"), Mark(-10f, 0.27f, "10"), Mark(-5f, 0.5f, "5"), Mark(0f, 0.76f, "0"), Mark(3f, 1f, "+3"))
private val STRIP_SCALE =
  listOf(Mark(-40f, 0f, "−40"), Mark(-20f, 0.25f, "−20"), Mark(-10f, 0.48f, "−10"), Mark(-5f, 0.68f, "−5"), Mark(0f, 0.84f, "0"), Mark(3f, 1f, "+3 dB"))

/** Where [db] falls on a scale whose marks aren't evenly spaced. */
private fun at(scale: List<Mark>, db: Float): Float {
  if (db <= scale.first().db) return 0f
  for (i in 1 until scale.size) {
    val a = scale[i - 1]
    val b = scale[i]
    if (db <= b.db) return a.at + (b.at - a.at) * (db - a.db) / (b.db - a.db)
  }
  return 1f
}

/** The chosen visual, as a button that opens the sheet where it can be changed. */
@Composable
fun VisualButton(visual: Visual, motion: LiveMotion, play: PlayState, height: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
  LiveVisual(
    visual, motion, play, height,
    modifier
      .clip(RoundedCornerShape(8.dp))
      .clickable(role = Role.Button, onClickLabel = "change", onClick = onClick)
      .semantics { contentDescription = "Visual: ${visual.label}" },
  )
}

/**
 * Draws [visual] at a fixed [height]. Stopped: lamps out. Connecting, or animations turned off:
 * lit but still. [small]: the picker's thumbnail, without letters.
 */
@Composable
fun LiveVisual(visual: Visual, motion: LiveMotion, play: PlayState, height: Dp, modifier: Modifier = Modifier, small: Boolean = false) {
  DisposableEffect(motion) {
    motion.shown++
    onDispose { motion.shown-- }
  }
  val measurer = rememberTextMeasurer()
  val font = LocalCondensed.current
  val letters = remember(measurer, font) { Letters(measurer, TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold)) }
  val look = when {
    play == PlayState.Stopped -> Look.Off
    play == PlayState.Connecting || motion.still -> Look.Waiting
    else -> Look.Live
  }
  Canvas(modifier.fillMaxWidth().height(height)) {
    motion.tick // redraw with each new picture, without recomposing
    when (visual) {
      Visual.Off -> Unit
      Visual.Bars -> bars(motion, look, small)
      Visual.Meters -> meters(motion, look, small, letters)
      Visual.Strips -> strips(motion, look, small, letters)
    }
  }
}

/** Keeps the scales' measured letters, so drawing 60 times a second doesn't measure them again. */
private class Letters(private val measurer: TextMeasurer, private val style: TextStyle) {
  private val kept = HashMap<String, TextLayoutResult>()

  fun DrawScope.draw(text: String, center: Offset, size: Dp, color: Color, anchor: Float = 0.5f) {
    val laid = kept.getOrPut("$text ${size.value} $density $fontScale") { measurer.measure(text, style.copy(fontSize = size.toSp())) }
    drawText(laid, color, Offset(center.x - laid.size.width * anchor, center.y - laid.size.height / 2f))
  }
}

private fun DrawScope.bars(m: LiveMotion, look: Look, small: Boolean) {
  val n = if (small) 8 else SoundFrame.BANDS
  val gap = (if (small) 2 else 4).dp.toPx()
  val pitch = (if (small) 5 else 6).dp.toPx()
  val thick = pitch - 2.dp.toPx()
  val wide = (size.width - gap * (n - 1)) / n
  val rows = ((size.height + 2.dp.toPx()) / pitch).toInt()
  val dot = (if (small) 1 else 2).dp.toPx()
  val unlit = if (look == Look.Off) Board.rule else Board.brandSoft
  for (i in 0 until n) {
    val b = if (small) (i * 2.6f).roundToInt() else i
    val x = i * (wide + gap)
    val lit = when (look) {
      Look.Off -> 0
      Look.Waiting -> 1
      Look.Live -> max(1, (m.bands[b] * rows).roundToInt())
    }
    for (r in 0 until rows) {
      drawRect(if (r < lit) Board.brand else unlit, Offset(x, size.height - r * pitch - thick), Size(wide, thick))
    }
    if (look == Look.Live) {
      val p = (m.bandPeaks[b] * rows).roundToInt().coerceIn(lit, max(lit, rows - 1))
      if (p < rows) drawCircle(Board.ink, dot, Offset(x + wide / 2, size.height - p * pitch - thick / 2))
    }
  }
}

private fun DrawScope.meters(m: LiveMotion, look: Look, small: Boolean, letters: Letters) {
  val count = if (small) 1 else 2
  val gap = if (small) 0f else 12.dp.toPx()
  val wide = (size.width - gap) / count
  val h = size.height
  val off = look == Look.Off
  val short = h < 70.dp.toPx()
  val half = (if (short) 36f else 42f) * PI.toFloat() / 180
  val radius = (wide / 2 - (if (small) 6 else 24).dp.toPx()) / sin(half)
  val top = if (small) 9.dp.toPx() else if (short) 20.dp.toPx() else h * 0.32f
  fun angle(t: Float) = -PI.toFloat() / 2 - half + 2 * half * t
  fun degrees(a: Float) = a * 180 / PI.toFloat()
  val zero = NEEDLE_SCALE.first { it.db == 0f }.at

  for (c in 0 until count) {
    val left = c * (wide + gap)
    val pivot = Offset(left + wide / 2, top + radius)
    fun on(a: Float, r: Float) = Offset(pivot.x + cos(a) * r, pivot.y + sin(a) * r)
    fun arc(color: Color, from: Float, to: Float, r: Float, width: Dp) {
      val box = Rect(pivot, r)
      drawArc(color, degrees(angle(from)), degrees(angle(to) - angle(from)), false, box.topLeft, box.size, style = Stroke(width.toPx()))
    }
    drawRoundRect(Board.tile, Offset(left, 0f), Size(wide, h), CornerRadius((if (small) 3 else 8).dp.toPx()))
    clipRect(left, 0f, left + wide, h) {
      arc(if (off) Board.dim else Board.muted, 0f, zero, radius, if (small) 1.5.dp else 2.dp)
      if (off) arc(Board.dim, zero, 1f, radius, 2.dp)
      else arc(Board.bad, zero, 1f, radius + (if (small) 0.5 else 1.5).dp.toPx(), if (small) 2.5.dp else 5.dp)
      if (!small) {
        for (mark in NEEDLE_SCALE) {
          val a = angle(mark.at)
          val color = if (off) Board.dim else if (mark.db >= 0) Board.bad else Board.muted
          drawLine(color, on(a, radius), on(a, radius + 5.dp.toPx()), 1.5.dp.toPx())
          with(letters) { draw(mark.text, on(a, radius + 12.dp.toPx()), if (h > 100.dp.toPx()) 14.dp else 12.dp, color) }
        }
        with(letters) { draw(if (c == 0) "L" else "R", Offset(left + wide - 12.dp.toPx(), h - 12.dp.toPx()), 14.dp, if (off) Board.dim else Board.muted) }
      }
      val a = angle(if (look == Look.Live) m.needles[c] else 0f)
      drawLine(if (off) Board.dim else Board.brand, pivot, on(a, radius - (if (small) 1 else 3).dp.toPx()), (if (small) 1.5 else 2.5).dp.toPx())
    }
  }
}

private fun DrawScope.strips(m: LiveMotion, look: Look, small: Boolean, letters: Letters) {
  val left = if (small) 0f else 20.dp.toPx()
  val n = if (small) 12 else 32
  val gap = 2.dp.toPx()
  val wide = (size.width - left - gap * (n - 1)) / n
  val middle = (if (small) 6 else if (size.height < 70.dp.toPx()) 16 else 20).dp.toPx()
  val tall = (size.height - middle) / 2
  val off = look == Look.Off
  val loudFrom = (n * STRIP_SCALE.first { it.db == 0f }.at).roundToInt()
  for (c in 0..1) {
    val y = if (c == 0) 0f else size.height - tall
    val lit = when (look) {
      Look.Off -> 0
      Look.Waiting -> 1
      Look.Live -> max(1, (m.strips[c] * n).roundToInt())
    }
    val peak = if (look == Look.Live) (m.stripPeaks[c] * n).roundToInt().coerceAtMost(n - 1) else -1
    if (!small) with(letters) { draw(if (c == 0) "L" else "R", Offset(0f, y + tall / 2), 16.dp, if (off) Board.dim else Board.muted, anchor = 0f) }
    for (i in 0 until n) {
      val loud = i >= loudFrom
      val color = when {
        off -> Board.rule
        i < lit -> if (loud) Board.bad else Board.brand
        i == peak -> if (loud) Board.bad else Board.ink
        loud -> Board.badSoft
        else -> Board.brandSoft
      }
      drawRect(color, Offset(left + i * (wide + gap), y), Size(wide, tall))
    }
  }
  if (!small) {
    for (mark in STRIP_SCALE) {
      val color = if (off) Board.dim else if (mark.db >= 0) Board.bad else Board.muted
      // The end labels line up with the strip's ends.
      with(letters) { draw(mark.text, Offset(left + (size.width - left) * mark.at, size.height / 2), 12.dp, color, anchor = if (mark.at == 0f || mark.at == 1f) mark.at else 0.5f) }
    }
  }
}
