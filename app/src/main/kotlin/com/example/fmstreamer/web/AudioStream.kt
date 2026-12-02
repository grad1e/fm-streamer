package com.example.fmstreamer.web

import com.example.fmstreamer.audio.LiveBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.OutputStream

/** Sends the live audio to players and counts them. */
class AudioStream(private val live: LiveBuffer) {

  private val _listeners = MutableStateFlow(0)

  /** Players connected right now. */
  val listeners: StateFlow<Int> = _listeners.asStateFlow()

  /**
   * Writes AAC frames to [out] as they're encoded, until the player disconnects (the write fails)
   * or the caller is cancelled. A new player first gets a short burst of recent audio so it starts
   * at once; after a station change ([mark]) it starts exactly where the new station begins.
   * When the audio format changes ([LiveBuffer.newFormat]) it ends, and the page reconnects.
   */
  suspend fun send(out: OutputStream, mark: Long?) {
    _listeners.update { it + 1 }
    try {
      val format = live.format
      var n = mark?.takeIf { it <= live.next + LiveBuffer.FRAMES_PER_SECOND } ?: (live.next - BURST_FRAMES)
      while (live.format == format) {
        val (got, frame) = live.get(n, WAIT_MS) ?: continue // radio off: wait for audio to come back
        if (live.format != format) break
        withContext(Dispatchers.IO) { out.write(frame) }
        n = got + 1
      }
    } finally {
      _listeners.update { it - 1 }
    }
  }

  /**
   * The first [length] bytes of recent audio (at most [MAX_SAMPLE_BYTES]), for a player that asks
   * for a small byte range before it plays; null when there's no audio yet (the radio is off).
   */
  suspend fun sample(length: Int): ByteArray? {
    val want = length.coerceIn(1, MAX_SAMPLE_BYTES)
    val out = java.io.ByteArrayOutputStream()
    var n = live.next - BURST_FRAMES
    while (out.size() < want) {
      val (got, frame) = live.get(n, SAMPLE_WAIT_MS) ?: return null
      out.write(frame)
      n = got + 1
    }
    return out.toByteArray().copyOf(want)
  }

  private companion object {
    const val MAX_SAMPLE_BYTES = 64 * 1024
    const val SAMPLE_WAIT_MS = 2_000L
    /** Recent audio sent to a new player so it starts straight away (~2 s). */
    const val BURST_FRAMES = 2 * LiveBuffer.FRAMES_PER_SECOND
    const val WAIT_MS = 5_000L
  }
}
