package com.example.fmstreamer.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.fmstreamer.closeOnCancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** What the stream is encoded as, for the station details. */
data class StreamFormat(val codec: String, val kbps: Int, val sampleRate: Int, val channels: Int)

/**
 * Encodes PCM (44.1 kHz stereo 16-bit) to AAC in ADTS frames for a [LiveBuffer]: AAC-LC, or with
 * [highEfficiency] HE-AAC (AAC-LC at half the sample rate plus SBR, which rebuilds the high
 * frequencies; much better sound at low bitrates). If the phone's encoder refuses HE-AAC it
 * falls back to AAC-LC.
 */
class AacEncoder(private val bitrate: Int, private val highEfficiency: Boolean = false) {
  /** HE-AAC is being produced (the ADTS header then describes the half-rate core). */
  @Volatile private var he = false

  /**
   * Encodes [pcm] into [out] until the caller is cancelled or the PCM source closes. Cancellation
   * closes [pcm], which is what unblocks a read waiting for audio that isn't coming (radio off).
   * Codec failures are thrown to the caller. [onFormat] gets the format really used, once known.
   */
  suspend fun encode(pcm: ParcelFileDescriptor, out: LiveBuffer, onFormat: (StreamFormat) -> Unit = {}) = withContext(Dispatchers.IO) {
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    try {
      he = highEfficiency && runCatching { codec.configure(format(he = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
        .onFailure { Log.w(TAG, "HE-AAC refused, using AAC-LC: ${it.message}") }
        .isSuccess
      if (!he) {
        if (highEfficiency) codec.reset() // a refused configure can leave the codec in its error state
        codec.configure(format(he = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      }
      Log.i(TAG, "encoding ${if (he) "HE-AAC" else "AAC-LC"} at ${bitrate / 1000} kbps")
      codec.start()
      onFormat(StreamFormat(if (he) "HE-AAC" else "AAC-LC", bitrate / 1000, RATE, channels = 2))
      closeOnCancel(pcm) {
        ParcelFileDescriptor.AutoCloseInputStream(pcm).use { pump(it, codec, out) }
      }
    } catch (e: IOException) {
      Log.i(TAG, "audio source closed: ${e.message}")
    } finally {
      runCatching { pcm.close() }
      runCatching { codec.stop() }
      codec.release()
      Log.i(TAG, "encoder ended")
    }
  }

  private fun format(he: Boolean) = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
    setInteger(
      MediaFormat.KEY_AAC_PROFILE,
      if (he) MediaCodecInfo.CodecProfileLevel.AACObjectHE else MediaCodecInfo.CodecProfileLevel.AACObjectLC,
    )
    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
  }

  private suspend fun pump(input: InputStream, codec: MediaCodec, out: LiveBuffer) {
    val info = MediaCodec.BufferInfo()
    val buf = ByteArray(4096)
    var samples = 0L
    while (true) {
      currentCoroutineContext().ensureActive()
      val r = input.read(buf)
      if (r < 0) return
      var off = 0
      while (off < r) {
        val idx = codec.dequeueInputBuffer(10_000)
        if (idx < 0) { drain(codec, info, out); continue }
        val ib = codec.getInputBuffer(idx)!!
        ib.clear()
        val n = minOf(ib.remaining(), r - off)
        ib.put(buf, off, n)
        codec.queueInputBuffer(idx, 0, n, samples * 1_000_000 / RATE, 0)
        samples += n / 4
        off += n
      }
      drain(codec, info, out)
    }
  }

  private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, out: LiveBuffer) {
    while (true) {
      val idx = codec.dequeueOutputBuffer(info, 0)
      if (idx < 0) return
      if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
        val ob = codec.getOutputBuffer(idx)!!
        val frame = ByteArray(info.size + ADTS_HEADER)
        adtsHeader(frame, frame.size, he)
        ob.position(info.offset)
        ob.get(frame, ADTS_HEADER, info.size)
        out.add(frame)
      }
      codec.releaseOutputBuffer(idx, false)
    }
  }

  companion object {
    private const val TAG = "AacEncoder"
    const val RATE = 44100
    private const val ADTS_HEADER = 7

    /**
     * 7-byte ADTS header: MPEG-4 AAC-LC, 2 channels, no CRC. For HE-AAC ([he]) it describes the
     * AAC-LC core at 22.05 kHz; decoders find the SBR part in the frames themselves ("implicit
     * signalling", the usual way to carry HE-AAC in ADTS) and play it at 44.1 kHz.
     */
    fun adtsHeader(b: ByteArray, len: Int, he: Boolean = false) {
      val profile = 1 // AAC-LC is object type 2; ADTS stores type - 1
      val freq = if (he) 7 else 4 // 22.05 kHz or 44.1 kHz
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
