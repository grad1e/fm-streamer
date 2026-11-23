package com.example.fmstreamer

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import rikka.shizuku.Shizuku

/** App-side handle on [FmEngine]: binds it through Shizuku and reads its live audio. */
object DirectRadio {
  private const val TAG = "DirectRadio"

  @Volatile
  var engine: IFmEngine? = null
    private set

  /** Called when the engine connects (true) or goes away (false). */
  @Volatile
  var onEngine: ((Boolean) -> Unit)? = null

  /** Shizuku is running and this app may use it. */
  fun shizukuReady(): Boolean = runCatching {
    Shizuku.pingBinder() && !Shizuku.isPreV11() &&
      Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
  }.getOrDefault(false)

  fun bind(c: Context): Boolean {
    if (!shizukuReady()) return false
    Shizuku.bindUserService(args(c), connection)
    return true
  }

  /** Shizuku is running but hasn't been allowed for this app yet. */
  fun needsPermission(): Boolean = runCatching {
    Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
  }.getOrDefault(false)

  fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

  fun unbind(c: Context) {
    runCatching { Shizuku.unbindUserService(args(c), connection, true) }
    engine = null
  }

  private fun args(c: Context) =
    Shizuku.UserServiceArgs(ComponentName(c.packageName, FmEngine::class.java.name))
      .daemon(false)
      .processNameSuffix("fmengine")
      .debuggable(false)
      // a new APK gets a fresh engine process
      .version((c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime / 1000).toInt())

  private val connection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      if (binder == null || !binder.pingBinder()) return
      engine = IFmEngine.Stub.asInterface(binder)
      Log.i(TAG, "engine connected")
      onEngine?.invoke(true)
    }

    override fun onServiceDisconnected(name: ComponentName?) {
      engine = null
      Log.w(TAG, "engine disconnected")
      onEngine?.invoke(false)
    }
  }
}
