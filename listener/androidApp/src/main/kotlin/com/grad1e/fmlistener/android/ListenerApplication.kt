package com.grad1e.fmlistener.android

import android.app.Application
import android.os.Build
import com.grad1e.fmlistener.PrefsStore
import com.grad1e.fmlistener.data.ListenerModel
import com.grad1e.fmlistener.data.RadioApi
import com.grad1e.fmlistener.data.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Creates the app's few objects once. The model outlives the screen so playing goes on without it. */
class ListenerApplication : Application() {
  /** Owned by the app process: polling and the lock-screen text run here while playing. */
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  lateinit var session: Session
    private set
  lateinit var player: AndroidPlayer
    private set
  lateinit var model: ListenerModel
    private set

  /** Sent with every request; the radio's Users page shows it as "Android 16 · Pixel 9 · App". */
  val userAgent = "FM Listener app (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL})"

  override fun onCreate() {
    super.onCreate()
    session = Session(PrefsStore(this))
    player = AndroidPlayer(this)
    model = ListenerModel(session, RadioApi(session, userAgent), player, scope)
  }
}
