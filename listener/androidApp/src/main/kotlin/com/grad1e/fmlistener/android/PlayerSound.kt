package com.grad1e.fmlistener.android

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.grad1e.fmlistener.audio.Analyser
import com.grad1e.fmlistener.audio.Leveller
import com.grad1e.fmlistener.audio.Levelling
import com.grad1e.fmlistener.audio.SoundFrame
import com.grad1e.fmlistener.audio.SoundTools
import java.nio.ByteBuffer

/**
 * The decoded sound on its way to the speaker: levels its volume and measures it for the visuals.
 * The sound is processed about half a second before it is heard, so each measurement is kept with
 * its place in the stream and [read] picks the one being heard now.
 */
@OptIn(UnstableApi::class)
class PlayerSound : SoundTools {
  @Volatile
  override var levelling = Levelling.Off

  @Volatile
  override var watching = false

  /** Where ExoPlayer is in the stream, in ms. Set by [PlaybackService] while it runs. */
  var position: (() -> Long)? = null

  private val kept = Array(KEPT) { SoundFrame() }
  private val times = LongArray(KEPT) { NONE }
  private var next = 0

  override fun read(into: SoundFrame): Boolean {
    val now = (position ?: return false)() * 1000
    synchronized(kept) {
      var best = -1
      for (i in 0 until KEPT) {
        val t = times[i]
        if (t != NONE && t <= now && (best < 0 || t > times[best])) best = i
      }
      if (best < 0 || now - times[best] > STALE_US) return false
      into.copyFrom(kept[best])
    }
    return true
  }

  private fun keep(frame: SoundFrame, timeUs: Long) = synchronized(kept) {
    kept[next].copyFrom(frame)
    times[next] = timeUs
    next = (next + 1) % KEPT
  }

  private fun forget() = synchronized(kept) { times.fill(NONE) }

  fun renderers(context: Context): RenderersFactory = object : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
      DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(Processor())).build()
  }

  /** Runs on ExoPlayer's playback thread. */
  private inner class Processor : BaseAudioProcessor() {
    private var leveller: Leveller? = null
    private var analyser: Analyser? = null
    private var block = ShortArray(0)
    private var out = ShortArray(0)
    private var filled = 0
    private var startUs = 0L
    private var framesOut = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
      if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
      return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
      val format = inputAudioFormat
      // A reset flushes first, even when nothing was set up since the last one.
      if (format == AudioProcessor.AudioFormat.NOT_SET) return onReset()
      val l = Leveller(format.sampleRate, format.channelCount)
      leveller = l
      analyser = Analyser(format.sampleRate, format.channelCount)
      block = ShortArray(l.blockFrames * format.channelCount)
      out = ShortArray(block.size)
      filled = 0
      startUs = streamMetadata.positionOffsetUs
      framesOut = 0
      forget()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
      // At the end of a stream Media3 calls this with nothing before it takes what
      // [onQueueEndOfStream] put out; a new output buffer here would throw that away.
      if (!inputBuffer.hasRemaining()) return
      val l = leveller ?: return
      l.mode = levelling
      val input = inputBuffer.asShortBuffer()
      val blocks = (filled + input.remaining()) / block.size
      val output = replaceOutputBuffer(blocks * block.size * 2)
      while (input.hasRemaining()) {
        val n = minOf(block.size - filled, input.remaining())
        input.get(block, filled, n)
        filled += n
        if (filled == block.size) {
          filled = 0
          if (l.process(block, out)) emit(output)
        }
      }
      inputBuffer.position(inputBuffer.limit())
      output.flip()
    }

    override fun onQueueEndOfStream() {
      val l = leveller ?: return
      if (hasPendingOutput()) return
      val output = replaceOutputBuffer(Leveller.HOLD_BLOCKS * block.size * 2)
      while (l.drain(out)) emit(output)
      output.flip()
    }

    override fun onReset() {
      leveller = null
      analyser = null
      forget()
    }

    private fun emit(output: ByteBuffer) {
      output.asShortBuffer().put(out)
      output.position(output.position() + out.size * 2)
      val frames = out.size / inputAudioFormat.channelCount
      framesOut += frames
      val a = analyser
      if (watching && a != null && a.add(out, frames)) {
        keep(a.frame, startUs + framesOut * C.MICROS_PER_SECOND / inputAudioFormat.sampleRate)
      }
    }
  }

  private companion object {
    /** About 2 s of measurements: more than the sound ExoPlayer has ready ahead of the speaker. */
    const val KEPT = 64
    const val NONE = Long.MIN_VALUE
    const val STALE_US = 250_000L
  }
}
