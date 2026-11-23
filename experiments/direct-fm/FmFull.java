import android.hardware.radio.*;
import android.os.*;
import java.util.*;

/** Run as the adb shell user: tunes the FM radio through Android's broadcast radio service. */
public class FmFull {
  public static void main(String[] args) throws Exception {
    int khz = Integer.parseInt(args[0]);
    Looper.prepareMainLooper();
    android.content.Context ctx = null;
    try {
      Class<?> at = Class.forName("android.app.ActivityThread");
      Object t = at.getMethod("systemMain").invoke(null);
      ctx = (android.content.Context) at.getMethod("getSystemContext").invoke(t);
    } catch (Throwable e) { System.out.println("no system context: " + e); }
    RadioManager rm = new RadioManager(ctx);
    List<RadioManager.ModuleProperties> mods = new ArrayList<>();
    System.out.println("listModules=" + rm.listModules(mods) + " modules=" + mods.size());
    HandlerThread ht = new HandlerThread("cb"); ht.start();
    final long[] T0 = {System.currentTimeMillis()};
    final long[] tunedAt = {0};
    RadioTuner tuner = rm.openTuner(mods.get(0).getId(), null, true, new RadioTuner.Callback() {
      @Override public void onProgramInfoChanged(RadioManager.ProgramInfo info) {
        RadioMetadata md = info.getMetadata();
        System.out.println((System.currentTimeMillis() - T0[0]) + "ms programInfo " + info.getSelector()
            + " PS=" + (md == null ? null : md.getString("android.hardware.radio.metadata.RDS_PS"))
            + " RT=" + (md == null ? null : md.getString("android.hardware.radio.metadata.RDS_RT")));
      }
      @Override public void onTuneFailed(int r, ProgramSelector s) { System.out.println("tuneFailed " + r); }
      @Override public void onError(int s) { System.out.println("error " + s); }
    }, new Handler(ht.getLooper()));
    System.out.println("tuner=" + tuner + " opened in " + (System.currentTimeMillis() - T0[0]) + "ms");
    Thread.sleep(1000);
    T0[0] = System.currentTimeMillis();
    tuner.tune(ProgramSelector.createAmFmSelector(RadioManager.BAND_FM, khz));
    System.out.println("tune(" + khz + ") called");
    Thread.sleep(500);
    Class<?> ua = Class.forName("android.media.UnisocAudioManager");
    for (java.lang.reflect.Constructor<?> c : ua.getDeclaredConstructors()) System.out.println("ctor " + c);
    for (java.lang.reflect.Method m : ua.getDeclaredMethods()) if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) System.out.println("static " + m);
    Object uam = ua.getMethod("getInstance", android.content.Context.class).invoke(null, ctx);
    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(android.content.Context.AUDIO_SERVICE);
    java.lang.reflect.Method conn = ua.getMethod("setDeviceConnectionStateForFM", int.class, int.class, String.class, String.class);
    conn.invoke(uam, 0x100000, 1, "", "");
    System.out.println("FM audio path enabled");
    am.setParameters("FM_mute=0");
    am.setParameters("fm_record=1");
    Thread.sleep(1000);
    FmCap.main(new String[]{"1998", "6", "/data/local/tmp/fmboth.wav"});
    am.setParameters("fm_record=0");
    conn.invoke(uam, 0x100000, 0, "", "");
    tuner.close();
    System.out.println("closed");
    System.exit(0);
  }
}
