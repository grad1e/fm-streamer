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

  private companion object {
    /** Recent audio sent to a new player so it starts straight away (~2 s). */
    const val BURST_FRAMES = 2 * LiveBuffer.FRAMES_PER_SECOND
    const val WAIT_MS = 5_000L
  }
}
