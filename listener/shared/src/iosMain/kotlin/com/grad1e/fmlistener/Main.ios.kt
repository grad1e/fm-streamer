package com.grad1e.fmlistener

import androidx.compose.ui.window.ComposeUIViewController
import com.grad1e.fmlistener.data.ListenerModel
import com.grad1e.fmlistener.data.RadioApi
import com.grad1e.fmlistener.data.Session
import com.grad1e.fmlistener.data.Store
import com.grad1e.fmlistener.ui.ListenerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIDevice
import platform.UIKit.UIViewController

/** Saved strings in the app's NSUserDefaults. */
class UserDefaultsStore : Store {
  private val defaults = NSUserDefaults.standardUserDefaults

  override fun get(key: String): String? = defaults.stringForKey(key)

  override fun set(key: String, value: String?) {
    if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
  }
}

/** The app's objects, made once. The scope lives as long as the app, so playing goes on in the background. */
private object Graph {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private val device = UIDevice.currentDevice

  /** The radio's Users page shows this as "iPhone" or "iPad". */
  private val userAgent = "FM Listener app (${device.model}; ${device.systemName} ${device.systemVersion})"
  private val session = Session(UserDefaultsStore())
  val model = ListenerModel(session, RadioApi(session, userAgent), IosPlayer(scope), scope)
}

/** Called from Swift: the whole app as one view controller. */
fun MainViewController(): UIViewController = ComposeUIViewController { ListenerApp(Graph.model) }
