import android.media.AudioFormat;
import android.media.AudioRecord;
import java.io.*;

/** Run as the adb shell user: records N seconds from the FM tuner (source 1998) to a WAV and prints levels. */
public class FmCap {
  public static void main(String[] args) throws Exception {
    int src = args.length > 0 ? Integer.parseInt(args[0]) : 1998;
    int secs = args.length > 1 ? Integer.parseInt(args[1]) : 5;
    String outPath = args.length > 2 ? args[2] : "/data/local/tmp/fmcap.wav";
    int rate = 44100, ch = AudioFormat.CHANNEL_IN_STEREO, fmt = AudioFormat.ENCODING_PCM_16BIT;
    int min = AudioRecord.getMinBufferSize(rate, ch, fmt);
    AudioRecord r = new AudioRecord(src, rate, ch, fmt, Math.max(min * 4, 65536));
    System.out.println("state=" + r.getState() + " min=" + min);
    if (r.getState() != AudioRecord.STATE_INITIALIZED) { System.out.println("NOT INITIALIZED"); return; }
    r.startRecording();
    System.out.println("recordingState=" + r.getRecordingState());
    int total = rate * 4 * secs;
    byte[] pcm = new byte[total];
    int off = 0;
    long t0 = System.currentTimeMillis();
    while (off < total) {
      int n = r.read(pcm, off, Math.min(8192, total - off));
      if (n < 0) { System.out.println("read error " + n); break; }
      off += n;
    }
    r.stop(); r.release();
    long peak = 0; double sum = 0; int nonzero = 0;
    for (int i = 0; i + 1 < off; i += 2) {
      int s = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
      peak = Math.max(peak, Math.abs(s)); sum += (double) s * s; if (s != 0) nonzero++;
    }
    System.out.printf("bytes=%d in %dms peak=%d rms=%.1f nonzeroSamples=%d/%d%n",
        off, System.currentTimeMillis() - t0, peak, Math.sqrt(sum / Math.max(1, off / 2)), nonzero, off / 2);
    try (DataOutputStream o = new DataOutputStream(new FileOutputStream(outPath))) {
      o.writeBytes("RIFF"); o.writeInt(Integer.reverseBytes(36 + off)); o.writeBytes("WAVEfmt ");
      o.writeInt(Integer.reverseBytes(16)); o.writeShort(Short.reverseBytes((short) 1)); o.writeShort(Short.reverseBytes((short) 2));
      o.writeInt(Integer.reverseBytes(rate)); o.writeInt(Integer.reverseBytes(rate * 4));
      o.writeShort(Short.reverseBytes((short) 4)); o.writeShort(Short.reverseBytes((short) 16));
      o.writeBytes("data"); o.writeInt(Integer.reverseBytes(off)); o.write(pcm, 0, off);
    }
    System.out.println("wrote " + outPath);
  }
}
