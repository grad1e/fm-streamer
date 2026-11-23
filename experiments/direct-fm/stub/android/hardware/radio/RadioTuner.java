package android.hardware.radio;
public abstract class RadioTuner {
  public abstract void tune(ProgramSelector s);
  public abstract void close();
  public abstract static class Callback {
    public void onError(int status) {}
    public void onTuneFailed(int result, ProgramSelector s) {}
    public void onProgramInfoChanged(RadioManager.ProgramInfo info) {}
  }
}
