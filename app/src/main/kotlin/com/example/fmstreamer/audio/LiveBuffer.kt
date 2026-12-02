package com.example.fmstreamer.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The last few seconds of encoded audio as numbered AAC frames (ADTS), shared by every listener.
 * Each frame is 1024 samples (about 23 ms; 2048 samples, about 46 ms, for HE-AAC). One writer ([AacEncoder]), any number of readers.
 */
class LiveBuffer(private val capacity: Int = 10 * FRAMES_PER_SECOND) {
  private val frames = ArrayDeque<ByteArray>()
  private var first = 0L // number of frames[0]

  /** Number the next frame will get; readers suspend on it to wait for new audio. */
  private val nextFrame = MutableStateFlow(0L)

  val next: Long get() = nextFrame.value

  /** When the last frame arrived (to tell whether audio is flowing). */
  @Volatile var lastFrameAt = 0L
    private set

  fun add(frame: ByteArray) {
    synchronized(this) {
      frames.addLast(frame)
      if (frames.size > capacity) { frames.removeFirst(); first++ }
    }
    lastFrameAt = System.currentTimeMillis()
    nextFrame.value = next + 1
  }

  /** Counts format changes ([newFormat]); a reader stops when it changes. */
  @Volatile var format = 0
    private set

  /**
   * Drops buffered audio and tells every reader to stop, because the next frames are in another
   * format (AAC-LC ↔ HE-AAC). Players reconnect and start cleanly on the new format.
   */
  fun newFormat() = synchronized(this) {
    first += frames.size
    frames.clear()
    format++
  }

  /** Drops buffered audio (after the radio stops, so nobody later hears stale audio). */
  fun clear() = synchronized(this) {
    first += frames.size
    frames.clear()
  }

  /** Frame [n] (or the oldest still kept, if [n] is gone), waiting up to [waitMs] for it to be encoded. */
  suspend fun get(n: Long, waitMs: Long): Pair<Long, ByteArray>? {
    val end = System.currentTimeMillis() + waitMs
    while (true) {
      val (i, frame) = synchronized(this) {
        val i = maxOf(n, first)
        i to frames.getOrNull((i - first).toInt())
      }
      if (frame != null) return i to frame
      // frame i isn't encoded yet (i is at or past the newest): wait for it
      val left = end - System.currentTimeMillis()
      if (left <= 0) return null
      withTimeoutOrNull(left) { nextFrame.first { it > i } } ?: return null
    }
  }

  companion object {
    const val FRAMES_PER_SECOND = 44100 / 1024 + 1
  }
}
