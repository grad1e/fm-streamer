package com.example.fmstreamer.radio

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

/** Where Shizuku stands, for the app screen and the notification. */
/** [ACTIVE]: running and allowed (and connected, while streaming). [CONNECTING]: streaming, engine not bound yet. */
enum class ShizukuStatus { ACTIVE, CONNECTING, NEEDS_PERMISSION, NOT_RUNNING, NOT_INSTALLED }

/**
 * Binds [FmEngine] through Shizuku and keeps the connection while [open]: rebinds when Shizuku
 * comes (back) or is allowed, and reports the engine going away.
 */
class EngineConnection(private val context: Context) {

  private val _engine = MutableStateFlow<IFmEngine?>(null)

  /** The engine while it's connected. */
  val engine: StateFlow<IFmEngine?> = _engine.asStateFlow()

  @Volatile private var open = false

  /** Starts binding, now and whenever Shizuku becomes available. Call [close] when done. */
  fun open() {
    open = true
    Shizuku.addBinderReceivedListenerSticky(binderReceived)
    Shizuku.addBinderDeadListener(binderDead)
    Shizuku.addRequestPermissionResultListener(permissionResult)
  }

  fun close() {
    open = false
    Shizuku.removeBinderReceivedListener(binderReceived)
    Shizuku.removeBinderDeadListener(binderDead)
    Shizuku.removeRequestPermissionResultListener(permissionResult)
    // just disconnect: killing the engine process here races with a quick restart binding it again
    // (the radio is already off by now); it ends with this app's process or is replaced on update
    runCatching { Shizuku.unbindUserService(args(), connection, false) }
    _engine.value = null
  }

  /** Binds if Shizuku is ready and the engine isn't connected (e.g. only the engine process died). */
  fun bindIfNeeded(): Boolean {
    if (!open || _engine.value != null || !ready()) return false
    Shizuku.bindUserService(args(), connection)
    return true
  }

  /**
   * [ShizukuStatus.ACTIVE] means ready: running and allowed. The engine is only bound while
   * streaming ([open]), so with streaming off a missing engine is normal, not "connecting".
   */
  fun status(): ShizukuStatus = when {
    _engine.value != null -> ShizukuStatus.ACTIVE
    running() && !allowed() -> ShizukuStatus.NEEDS_PERMISSION
    running() && !open -> ShizukuStatus.ACTIVE
    running() -> ShizukuStatus.CONNECTING
    context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null -> ShizukuStatus.NOT_RUNNING
    else -> ShizukuStatus.NOT_INSTALLED
  }

  fun requestPermission() = Shizuku.requestPermission(PERMISSION_REQUEST)

  private fun running() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
  private fun allowed() = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
  private fun ready() = running() && runCatching { !Shizuku.isPreV11() }.getOrDefault(false) && allowed()

  private val binderReceived = Shizuku.OnBinderReceivedListener { bindIfNeeded() }
  private val binderDead = Shizuku.OnBinderDeadListener { _engine.value = null }
  private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, result ->
    if (result == PackageManager.PERMISSION_GRANTED) bindIfNeeded()
  }

  private fun args() =
    Shizuku.UserServiceArgs(ComponentName(context.packageName, FmEngine::class.java.name))
      .daemon(false)
      .processNameSuffix("fmengine")
      .debuggable(false)
      // a new APK gets a fresh engine process
      .version((context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime / 1000).toInt())

  private val connection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
      if (binder == null || !binder.pingBinder()) return
      _engine.value = IFmEngine.Stub.asInterface(binder)
      Log.i(TAG, "engine connected")
    }

    override fun onServiceDisconnected(name: ComponentName?) {
      _engine.value = null
      Log.w(TAG, "engine disconnected")
    }
  }

  companion object {
    private const val TAG = "EngineConnection"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST = 3
  }
}
