package android.hardware.radio;

import java.util.List;
import java.util.Map;

/** Stub of the hidden framework class; signatures match the real one. */
public abstract class RadioTuner {
  public abstract void tune(ProgramSelector selector);
  public abstract void close();
  public static final int DIRECTION_UP = 0;
  public abstract int scan(int direction, boolean skipSubChannel);
  public ProgramList getDynamicProgramList(ProgramList.Filter filter) { throw new RuntimeException("stub"); }
  public Map<String, String> getParameters(List<String> keys) { throw new RuntimeException("stub"); }
  public abstract static class Callback {
    public void onError(int status) {}
    public void onTuneFailed(int result, ProgramSelector selector) {}
    public void onProgramInfoChanged(RadioManager.ProgramInfo info) {}
    public void onControlChanged(boolean control) {}
  }
}
