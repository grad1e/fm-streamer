package com.grad1e.fmlistener.audio

/** What a player that can reach the decoded sound offers. */
interface SoundTools {
  var levelling: Levelling

  /** True while a live visual is on screen. Nothing is analysed otherwise, to save battery. */
  var watching: Boolean

  /** Fills [into] with the levels of the sound coming out right now. False when there is none. Main thread. */
  fun read(into: SoundFrame): Boolean
}

/** One moment of sound, for the live visuals. */
class SoundFrame {
  /** Bass to treble, each 0 (silent) to 1 (loud). */
  val bands = FloatArray(BANDS)

  /** Loudness of the left and right speaker, in dB below the maximum ([FLOOR_DB] to 0). */
  var left = FLOOR_DB
  var right = FLOOR_DB

  fun copyFrom(other: SoundFrame) {
    other.bands.copyInto(bands)
    left = other.left
    right = other.right
  }

  companion object {
    const val BANDS = 20
    const val FLOOR_DB = -60f
  }
}
