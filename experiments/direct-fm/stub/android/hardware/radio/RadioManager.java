package android.hardware.radio;
public class RadioManager {
  public static final int BAND_FM = 1;
  public RadioManager(android.content.Context c) {}
  public int listModules(java.util.List<ModuleProperties> m) { return 0; }
  public RadioTuner openTuner(int id, BandConfig c, boolean withAudio, RadioTuner.Callback cb, android.os.Handler h) { return null; }
  public static class ModuleProperties { public int getId() { return 0; } }
  public static class BandConfig {}
  public static class ProgramInfo { public ProgramSelector getSelector() { return null; } public RadioMetadata getMetadata() { return null; } }
}
