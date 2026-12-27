package com.grad1e.fmlistener.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Turns 16-bit sound into about 30 [SoundFrame]s a second. Used from one thread. */
class Analyser(sampleRate: Int, private val channels: Int) {
  /** The newest frame, after [add] returned true. */
  val frame = SoundFrame()

  private val hop = max(1, sampleRate / FRAMES_PER_SECOND)
  private val recent = FloatArray(SIZE)
  private var at = 0
  private var since = 0
  private var sumLeft = 0.0
  private var sumRight = 0.0

  private val window = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * it / SIZE)).toFloat() }
  private val cosines = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
  private val sines = FloatArray(SIZE / 2) { sin(2 * PI * it / SIZE).toFloat() }
  private val re = FloatArray(SIZE)
  private val im = FloatArray(SIZE)

  /** Bins of each band: [edges] i until i+1, evenly spaced in pitch from [LOW] to [HIGH] Hz. */
  private val edges: IntArray
  private val tilt: FloatArray

  init {
    val top = min(HIGH, sampleRate * 0.45)
    val hz = DoubleArray(SoundFrame.BANDS + 1) { LOW * (top / LOW).pow(it / SoundFrame.BANDS.toDouble()) }
    edges = IntArray(hz.size) { (hz[it] * SIZE / sampleRate).toInt() }
    for (i in 1 until edges.size) edges[i] = max(edges[i], edges[i - 1] + 1)
    // Music has less energy the higher it goes; lift the treble so all columns move alike.
    tilt = FloatArray(SoundFrame.BANDS) { (TILT * log2(hz[it] / 1000)).toFloat() }
  }

  /** Adds [frames] frames of interleaved samples. True when [frame] is new. */
  fun add(samples: ShortArray, frames: Int): Boolean {
    var fresh = false
    for (f in 0 until frames) {
      val l = samples[f * channels] / 32768f
      val r = if (channels > 1) samples[f * channels + 1] / 32768f else l
      sumLeft += l * l
      sumRight += r * r
      recent[at] = (l + r) / 2
      at = (at + 1) % SIZE
      if (++since == hop) {
        frame.left = level(sumLeft / hop)
        frame.right = level(sumRight / hop)
        spectrum()
        since = 0
        sumLeft = 0.0
        sumRight = 0.0
        fresh = true
      }
    }
    return fresh
  }

  private fun level(power: Double): Float = (10 * log10(power + 1e-9)).toFloat().coerceIn(SoundFrame.FLOOR_DB, 0f)

  private fun spectrum() {
    for (i in 0 until SIZE) {
      re[i] = recent[(at + i) % SIZE] * window[i]
      im[i] = 0f
    }
    transform()
    for (b in 0 until SoundFrame.BANDS) {
      var power = 0f
      for (k in edges[b] until min(edges[b + 1], SIZE / 2)) power += re[k] * re[k] + im[k] * im[k]
      // A full-scale tone reads about 0 dB.
      val db = 20 * log10(sqrt(power) * 4 / SIZE + 1e-6f) + tilt[b]
      frame.bands[b] = ((db - QUIET) / (LOUD - QUIET)).coerceIn(0f, 1f)
    }
  }

  /** In-place radix-2 FFT of [re] and [im]. */
  private fun transform() {
    var j = 0
    for (i in 1 until SIZE) {
      var bit = SIZE shr 1
      while (j and bit != 0) {
        j = j xor bit
        bit = bit shr 1
      }
      j = j or bit
      if (i < j) {
        val r = re[i]; re[i] = re[j]; re[j] = r
        val m = im[i]; im[i] = im[j]; im[j] = m
      }
    }
    var length = 2
    while (length <= SIZE) {
      val half = length / 2
      val stride = SIZE / length
      for (start in 0 until SIZE step length) {
        for (k in 0 until half) {
          val c = cosines[k * stride]
          val s = -sines[k * stride]
          val a = start + k
          val b = a + half
          val r = re[b] * c - im[b] * s
          val m = re[b] * s + im[b] * c
          re[b] = re[a] - r
          im[b] = im[a] - m
          re[a] += r
          im[a] += m
        }
      }
      length *= 2
    }
  }

  companion object {
    private const val SIZE = 2048
    private const val FRAMES_PER_SECOND = 30
    private const val LOW = 50.0
    private const val HIGH = 15_000.0
    private const val TILT = 3.0

    /** The dB range the columns show. */
    private const val QUIET = -54f
    private const val LOUD = -12f
  }
}
