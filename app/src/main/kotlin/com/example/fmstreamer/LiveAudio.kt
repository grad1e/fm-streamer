package com.example.fmstreamer

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * The last few seconds of encoded audio, as numbered AAC frames (ADTS), shared by every listener.
 * Each frame is 1024 samples (about 23 ms).
 */
class Broadcaster(private val capacity: Int = 10 * FRAMES_PER_SECOND) {
  private val frames = ArrayDeque<ByteArray>()
  private var first = 0L // number of frames[0]

  /** Number the next frame will get. */
  val next: Long @Synchronized get() = first + frames.size

  /** When the last frame arrived (to tell whether audio is flowing). */
  @Volatile var lastFrameAt = 0L
    private set

  @Synchronized fun add(frame: ByteArray) {
    frames.addLast(frame)
    if (frames.size > capacity) { frames.removeFirst(); first++ }
    lastFrameAt = System.currentTimeMillis()
    (this as Object).notifyAll()
  }

  /** Drops buffered audio (after the radio stops, so nobody later hears stale audio). */
  @Synchronized fun clear() {
    first += frames.size
    frames.clear()
  }

  /** Frame [n] (or the oldest still kept, if [n] is gone), waiting up to [waitMs] for it. */
  @Synchronized fun get(n: Long, waitMs: Long): Pair<Long, ByteArray>? {
    val end = System.currentTimeMillis() + waitMs
    while (n >= first + frames.size) {
      val left = end - System.currentTimeMillis()
      if (left <= 0) return null
      (this as Object).wait(left)
    }
    val i = maxOf(n, first)
    return i to frames[(i - first).toInt()]
  }

  companion object {
    const val FRAMES_PER_SECOND = 44100 / 1024 + 1
  }
}

/** Encodes the engine's PCM (44.1 kHz stereo 16-bit) to AAC-LC in ADTS frames for the [Broadcaster]. */
class AacEncoder(private val out: Broadcaster, private val bitrate: Int) {
  @Volatile private var running = false

  fun start(pcm: ParcelFileDescriptor) {
    running = true
    thread(name = "aac-encoder", isDaemon = true) {
      try {
        ParcelFileDescriptor.AutoCloseInputStream(pcm).use { encode(it) }
      } catch (e: Exception) {
        Log.w(TAG, "encoder stopped", e)
      }
      Log.i(TAG, "encoder ended")
    }
  }

  fun stop() { running = false }

  private fun encode(input: InputStream) {
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
      setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
      setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
      setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    codec.start()
    val info = MediaCodec.BufferInfo()
    val buf = ByteArray(4096)
    var samples = 0L
    try {
      while (running) {
        val r = input.read(buf)
        if (r < 0) break
        var off = 0
        while (off < r) {
          val idx = codec.dequeueInputBuffer(10_000)
          if (idx < 0) { drain(codec, info); continue }
          val ib = codec.getInputBuffer(idx)!!
          ib.clear()
          val n = minOf(ib.remaining(), r - off)
          ib.put(buf, off, n)
          codec.queueInputBuffer(idx, 0, n, samples * 1_000_000 / RATE, 0)
          samples += n / 4
          off += n
        }
        drain(codec, info)
      }
    } finally {
      runCatching { codec.stop() }
      codec.release()
    }
  }

  private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo) {
    while (true) {
      val idx = codec.dequeueOutputBuffer(info, 0)
      if (idx < 0) return
      if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
        val ob = codec.getOutputBuffer(idx)!!
        val frame = ByteArray(info.size + 7)
        adtsHeader(frame, frame.size)
        ob.position(info.offset)
        ob.get(frame, 7, info.size)
        out.add(frame)
      }
      codec.releaseOutputBuffer(idx, false)
    }
  }

  companion object {
    private const val TAG = "AacEncoder"
    const val RATE = 44100

    /** 7-byte ADTS header: MPEG-4 AAC-LC, 44.1 kHz (index 4), 2 channels, no CRC. */
    fun adtsHeader(b: ByteArray, len: Int) {
      val profile = 1 // AAC-LC is object type 2; ADTS stores type - 1
      val freq = 4
      val ch = 2
      b[0] = 0xFF.toByte()
      b[1] = 0xF1.toByte()
      b[2] = ((profile shl 6) or (freq shl 2) or (ch shr 2)).toByte()
      b[3] = (((ch and 3) shl 6) or (len shr 11)).toByte()
      b[4] = ((len shr 3) and 0xFF).toByte()
      b[5] = (((len and 7) shl 5) or 0x1F).toByte()
      b[6] = 0xFC.toByte()
    }
  }
}
