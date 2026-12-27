package com.grad1e.fmlistener.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/**
 * How strongly loud and quiet parts are pulled to the same loudness.
 * [strength]: the share of the difference that is removed. [boost] and [cut]: the most it turns up or down, in dB.
 */
enum class Levelling(internal val strength: Float, internal val boost: Float, internal val cut: Float) {
  Off(0f, 0f, 0f),
  Light(0.4f, 5f, 8f),
  Medium(0.7f, 9f, 14f),
  Heavy(0.95f, 14f, 20f),
}

/**
 * Evens out the loudness of a live 16-bit stream. It doesn't know what an ad is; it only measures
 * how loud the sound is (weighted like the ear, ITU-R BS.1770) and steers it toward [TARGET].
 *
 * Sound is held for [HOLD_BLOCKS] blocks, so a jump in loudness is seen before it is played:
 * - turning down is fast, turning up is slow, so pauses between words don't pump up the hiss;
 * - near silence, and in short pauses, it leaves the volume where it was;
 * - a peak limiter keeps a turned-up voice from distorting.
 *
 * Off passes the samples through unchanged (still held, so switching never skips or repeats sound).
 * Used from the audio thread only, except [mode].
 */
class Leveller(sampleRate: Int, private val channels: Int) {
  @Volatile
  var mode: Levelling = Levelling.Off

  /** Frames in one block (5 ms). [process] takes and gives exactly one block. */
  val blockFrames: Int = max(1, sampleRate / BLOCKS_PER_SECOND)

  private val size = blockFrames * channels
  private val held = Array(HOLD_BLOCKS) { ShortArray(size) }
  private val peaks = FloatArray(HOLD_BLOCKS)
  private var at = 0
  private var filled = 0

  private val filters = Array(channels) { Weighting(sampleRate) }

  private var fast = 0.0
  private var slow = 0.0
  private var heard = 0
  private var quietFor = 0

  private var gainDb = 0f
  private var gain = 1f
  private var limit = 1f
  private var release = 1f

  /** Highest peak allowed now. It slides between [CEILING] and full scale (Off), so a switch can't tick. 0: not set yet. */
  private var ceiling = 0f

  /** Forgets the sound so far (a new stream or station). */
  fun reset() {
    at = 0
    filled = 0
    fast = 0.0
    slow = 0.0
    heard = 0
    quietFor = 0
    gainDb = 0f
    gain = 1f
    limit = 1f
    release = 1f
    ceiling = 0f
    filters.forEach { it.reset() }
  }

  /**
   * Takes one block of interleaved samples and writes the block from [HOLD_BLOCKS] blocks ago to
   * [out]. Returns false while the hold is still filling and there is nothing to play yet.
   */
  fun process(input: ShortArray, out: ShortArray): Boolean {
    val ready = filled == HOLD_BLOCKS
    if (ready) held[at].copyInto(out)
    val playedPeak = peaks[at]

    measure(input)
    input.copyInto(held[at])
    peaks[at] = peak(input)
    at = (at + 1) % HOLD_BLOCKS
    if (!ready) {
      filled++
      return false
    }
    // The next block to play is now the oldest held one.
    apply(out, playedPeak, peaks[at])
    return true
  }

  /** The blocks still held, oldest first, at the end of a stream. Call until it returns false. */
  fun drain(out: ShortArray): Boolean {
    if (filled == 0) return false
    val oldest = (at - filled + HOLD_BLOCKS) % HOLD_BLOCKS
    held[oldest].copyInto(out)
    val next = if (filled > 1) peaks[(oldest + 1) % HOLD_BLOCKS] else 0f
    filled--
    apply(out, peaks[oldest], next)
    return true
  }

  private fun measure(input: ShortArray) {
    var sum = 0.0
    for (c in 0 until channels) {
      val f = filters[c]
      var i = c
      while (i < size) {
        val y = f.next(input[i] / 32768.0)
        sum += y * y
        i += channels
      }
    }
    // BS.1770 adds the channels, so one channel of mono counts as both speakers.
    val energy = sum / blockFrames * (if (channels == 1) 2 else 1)
    if (energy < SILENCE) return
    // A short pause is not a quiet programme: wait before believing it.
    if (heard > 0 && energy < slow * PAUSE) {
      if (++quietFor < PAUSE_BLOCKS) return
    } else {
      quietFor = 0
    }
    heard++
    fast += (energy - fast) * max(FAST, 1.0 / heard)
    slow += (energy - slow) * max(SLOW, 1.0 / heard)
  }

  private fun apply(out: ShortArray, peak: Float, nextPeak: Float) {
    val m = mode
    val top = if (m == Levelling.Off) 1f else CEILING
    ceiling = if (ceiling == 0f) top else top.coerceIn(ceiling - CEILING_STEP, ceiling + CEILING_STEP)
    val first = heard in 1..HOLD_BLOCKS + 1 && gainDb == 0f
    val wanted = when {
      m == Levelling.Off -> 0f
      heard == 0 -> gainDb
      else -> {
        val loudness = -0.691f + 10f * log10(max(fast, slow)).toFloat()
        ((TARGET - loudness) * m.strength).coerceIn(-m.cut, m.boost)
      }
    }
    // At the start of a stream go straight there; nothing has been heard yet.
    gainDb = when {
      first -> wanted
      wanted < gainDb -> gainDb + max((wanted - gainDb) * DOWN, -DOWN_MAX)
      else -> min(gainDb + UP_MAX, wanted)
    }
    val from = if (first) db(gainDb) else gain
    val to = if (abs(gainDb) < 0.01f && m == Levelling.Off) 1f else db(gainDb)
    gain = to
    if (m == Levelling.Off && from == 1f && to == 1f && limit == 1f) {
      release = 1f
      return
    }

    // Both ends of a block stay within what this block and its neighbour allow, so no sample in
    // between can go over the ceiling.
    val loudest = max(from, to)
    val here = room(peak, loudest)
    val next = room(nextPeak, if (wanted > gainDb) db(min(gainDb + UP_MAX, wanted)) else to)
    release = min(1f, min(here, release + RELEASE))
    val limitFrom = min(limit, here)
    val limitTo = min(release, next)
    limit = limitTo

    val start = from * limitFrom
    val step = (to * limitTo - start) / blockFrames
    var g = start
    var i = 0
    while (i < size) {
      for (c in 0 until channels) {
        out[i + c] = (out[i + c] * g).toInt().coerceIn(-32768, 32767).toShort()
      }
      g += step
      i += channels
    }
  }

  private fun room(peak: Float, gain: Float): Float = if (peak * gain <= ceiling) 1f else ceiling / (peak * gain)

  private fun peak(block: ShortArray): Float {
    var p = 0
    for (s in block) p = max(p, abs(s.toInt()))
    return p / 32768f
  }

  private fun db(x: Float): Float = 10f.pow(x / 20f)

  companion object {
    /** Loudness everything is pulled toward, in LUFS. */
    const val TARGET = -14f

    private const val BLOCKS_PER_SECOND = 200

    /** How far ahead it listens: 0.2 s. */
    const val HOLD_BLOCKS = 40

    /** Follow speeds per 5 ms block: about 0.3 s for getting louder, 1.5 s for getting quieter. */
    private const val FAST = 1.0 / 60
    private const val SLOW = 1.0 / 300

    /** Below about -50 LUFS it's noise or nothing: don't turn that up. */
    private const val SILENCE = 1e-5

    /** Sound 15 dB below the recent loudness is a pause, unless it lasts 1.5 s. */
    private const val PAUSE = 0.03
    private const val PAUSE_BLOCKS = 300

    private const val DOWN = 0.05f
    private const val DOWN_MAX = 0.5f

    /** Turns up at most 3 dB a second. */
    private const val UP_MAX = 3f / BLOCKS_PER_SECOND

    /** Highest peak it lets out while levelling: -1 dB. */
    private const val CEILING = 0.891f
    private const val CEILING_STEP = (1f - CEILING) / 40

    /** The limiter lets go over about 0.2 s. */
    private const val RELEASE = 1f / 40
  }
}

/** The BS.1770 "K" weighting for one channel: less bass, a little more treble, like the ear. */
private class Weighting(rate: Int) {
  private val shelf: Biquad
  private val highPass: Biquad

  init {
    val k = tan(PI * 1681.974450955533 / rate)
    val vh = 10.0.pow(3.999843853973347 / 20)
    val vb = vh.pow(0.4996667741545416)
    val q = 0.7071752369554196
    val a0 = 1 + k / q + k * k
    shelf = Biquad(
      (vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0,
      2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0,
    )
    val k2 = tan(PI * 38.13547087602444 / rate)
    val q2 = 0.5003270373238773
    val b0 = 1 + k2 / q2 + k2 * k2
    highPass = Biquad(1.0, -2.0, 1.0, 2 * (k2 * k2 - 1) / b0, (1 - k2 / q2 + k2 * k2) / b0)
  }

  fun next(x: Double): Double = highPass.next(shelf.next(x))

  fun reset() {
    shelf.reset()
    highPass.reset()
  }
}

private class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
  private var z1 = 0.0
  private var z2 = 0.0

  fun next(x: Double): Double {
    val y = b0 * x + z1
    z1 = b1 * x - a1 * y + z2
    z2 = b2 * x - a2 * y
    return y
  }

  fun reset() {
    z1 = 0.0
    z2 = 0.0
  }
}
