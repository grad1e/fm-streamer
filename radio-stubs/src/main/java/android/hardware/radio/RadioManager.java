package android.hardware.radio;

import android.content.Context;
import android.os.Handler;
import java.util.List;

/** Stub of the hidden framework class; signatures match the real one. */
public class RadioManager {
  public static final int BAND_FM = 1;
  public RadioManager(Context context) { throw new RuntimeException("stub"); }
  public int listModules(List<ModuleProperties> modules) { throw new RuntimeException("stub"); }
  public RadioTuner openTuner(int moduleId, BandConfig config, boolean withAudio, RadioTuner.Callback callback, Handler handler) { throw new RuntimeException("stub"); }

  public static class ModuleProperties { public int getId() { throw new RuntimeException("stub"); } }
  public static class BandConfig {}
  public static class ProgramInfo {
    public ProgramSelector getSelector() { throw new RuntimeException("stub"); }
    public RadioMetadata getMetadata() { throw new RuntimeException("stub"); }
    public int getSignalStrength() { throw new RuntimeException("stub"); }
  }
}
