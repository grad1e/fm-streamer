package com.example.fmstreamer

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
import android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
import android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD

/**
 * Presses buttons in the stock FM Radio app (com.android.fmradio) by their view IDs.
 * Third-party apps can't use the FM tuner directly, so we drive the stock app instead.
 * Callers must not run two of these operations at once (StreamService serialises them).
 */
class FmControlService : AccessibilityService() {

  data class FmState(
    val inForeground: Boolean,
    val playing: Boolean,
    val recording: Boolean,
    val frequency: String?,
    val station: String?,
    val radioText: String?,
  )

  override fun onServiceConnected() {
    instance = this
    Log.i(TAG, "accessibility service connected")
  }

  override fun onUnbind(intent: Intent?): Boolean {
    instance = null
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    instance = null
    super.onDestroy()
  }

  /** True while this app is driving the FM app, so its own visits to the station list don't count. */
  @Volatile private var automating = false
  @Volatile private var lastOwnClickAt = 0L
  private var userOnStationList = false

  /** Notices a person visiting the FM app's Radio Stations screen, and reports when they leave it. */
  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) return onClicked(event)
    if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
    if (event.packageName != FM_PKG) return
    val cls = event.className?.toString() ?: return
    when {
      cls.endsWith(".FmFavoriteActivity") -> if (!automating) userOnStationList = true
      cls.endsWith("Activity") && userOnStationList -> {
        userOnStationList = false
        Log.i(TAG, "station list closed by user")
        onStationListClosed?.invoke()
      }
    }
  }

  private inline fun <T> automate(block: () -> T): T {
    automating = true
    try {
      return block()
    } finally {
      automating = false
    }
  }

  override fun onInterrupt() = Unit

  // ---- helpers ----------------------------------------------------------------

  private fun fmRoot(): AccessibilityNodeInfo? =
    rootInActiveWindow?.takeIf { it.packageName == FM_PKG }

  private fun nodes(id: String): List<AccessibilityNodeInfo> =
    fmRoot()?.findAccessibilityNodeInfosByViewId("$FM_PKG:id/$id").orEmpty()

  private fun node(id: String): AccessibilityNodeInfo? = nodes(id).firstOrNull()

  /** A person (not this app) tapped the FM app's power button: report whether the radio is now on. */
  private fun onClicked(event: AccessibilityEvent) {
    if (event.packageName != FM_PKG) return
    if (System.currentTimeMillis() - lastOwnClickAt < OWN_CLICK_MS) return // our own click
    if (event.source?.viewIdResourceName != "$FM_PKG:id/play_button") return
    Thread {
      Thread.sleep(1_500) // let the FM app switch and update its button
      val on = state().playing
      Log.i(TAG, "power button pressed by user: radio ${if (on) "on" else "off"}")
      onUserPower?.invoke(on)
    }.start()
  }

  private fun clickNode(start: AccessibilityNodeInfo): Boolean {
    var n = start
    while (!n.isClickable) n = n.parent ?: return false
    lastOwnClickAt = System.currentTimeMillis()
    return n.performAction(ACTION_CLICK)
  }

  private fun waitFor(timeoutMs: Long = 5_000, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
      if (cond()) return true
      Thread.sleep(250)
    }
    return false
  }

  private fun walk(n: AccessibilityNodeInfo, f: (AccessibilityNodeInfo) -> Unit) {
    f(n)
    for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, f) }
  }

  private fun onMainScreen() = node("play_button") != null

  private fun onStationList() = node("station_list") != null

  // ---- main screen ------------------------------------------------------------

  /** Opens the FM app's main (player) screen. Returns true once it's showing. */
  fun bringToFront(): Boolean {
    if (onMainScreen()) return true
    val launch = Intent().setClassName(FM_PKG, "$FM_PKG.FmMainActivity")
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    runCatching { startActivity(launch) }.onFailure { Log.w(TAG, "launch failed", it) }
    repeat(4) {
      if (waitFor(2_500) { fmRoot() != null && onMainScreen() }) return true
      // On another FM screen (station list, recordings, a menu)? Go back.
      if (fmRoot() != null) performGlobalAction(GLOBAL_ACTION_BACK)
    }
    Log.w(TAG, "FM app main screen not reachable")
    return false
  }

  fun state(): FmState {
    val timer = Regex("""\d\d:\d\d:\d\d""")
    var recording = false
    fmRoot()?.let { walk(it) { n -> if (n.text?.let { t -> timer.matches(t) } == true) recording = true } }
    return FmState(
      inForeground = fmRoot() != null,
      playing = node("play_button")?.contentDescription?.toString() == "Stop FM radio",
      recording = recording,
      frequency = node("tv_perencet_set_perencet")?.text?.toString()?.trim(),
      station = node("station_rds_ps")?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
      radioText = node("station_rds_rt")?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
    )
  }

  fun click(id: String): Boolean {
    val n = node(id) ?: return false.also { Log.w(TAG, "button $id not found") }
    return clickNode(n)
  }

  // ---- station list -------------------------------------------------------------

  private fun openStationList(): Boolean {
    if (onStationList()) return true
    if (!bringToFront()) return false
    click("button_enter_to_stationlist")
    return waitFor { onStationList() }
  }

  private fun scrollListToTop() {
    repeat(10) {
      if (node("station_list")?.performAction(ACTION_SCROLL_BACKWARD) != true) return
      Thread.sleep(300)
    }
  }

  private fun leaveStationList() {
    if (onStationList()) performGlobalAction(GLOBAL_ACTION_BACK)
    waitFor(3_000) { onMainScreen() }
  }

  /** Frequencies (e.g. "91.9") from the FM app's Radio Stations list. Never triggers a re-scan. */
  fun readStations(): List<String> = automate {
    if (!openStationList()) return@automate emptyList()
    scrollListToTop()
    val seen = LinkedHashSet<String>()
    for (i in 0 until 10) {
      nodes("lv_station_freq").mapNotNullTo(seen) { it.text?.toString()?.removeSuffix("MHz")?.trim() }
      if (node("station_list")?.performAction(ACTION_SCROLL_FORWARD) != true) break
      Thread.sleep(400)
    }
    leaveStationList()
    seen.toList()
  }

  /** Tunes by tapping the station in the FM app's Radio Stations list. */
  fun tune(freq: String): Boolean = automate {
    if (!openStationList()) return@automate false
    scrollListToTop()
    var clicked = false
    for (i in 0 until 10) {
      val row = nodes("lv_station_freq").firstOrNull {
        it.text?.toString()?.removeSuffix("MHz")?.trim() == freq
      }
      if (row != null) {
        clicked = clickNode(row)
        break
      }
      if (node("station_list")?.performAction(ACTION_SCROLL_FORWARD) != true) break
      Thread.sleep(400)
    }
    Thread.sleep(1_500)
    leaveStationList()
    if (!clicked) Log.w(TAG, "station $freq not in list")
    clicked && waitFor(4_000) { state().frequency == freq }
  }

  // ---- delete confirmation ------------------------------------------------------

  /**
   * Presses "Allow" on Android's "Allow FM Streamer to delete …?" dialog. Only acts on a
   * media-provider dialog whose title names this app, so it can't approve anything else.
   */
  fun allowOwnDeleteRequest(timeoutMs: Long = 8_000): Boolean {
    val label = getString(R.string.app_name)
    var allow: AccessibilityNodeInfo? = null
    waitFor(timeoutMs) {
      val root = rootInActiveWindow ?: return@waitFor false
      if (root.packageName?.toString() !in MEDIA_PKGS) return@waitFor false
      val title = root.findAccessibilityNodeInfosByText("delete").any {
        val t = it.text?.toString().orEmpty()
        t.contains(label) && t.contains("delete", ignoreCase = true)
      }
      allow = root.findAccessibilityNodeInfosByText("Allow").firstOrNull { it.text?.toString() == "Allow" }
      title && allow != null
    }
    val a = allow ?: return false.also { Log.w(TAG, "delete dialog not found") }
    return clickNode(a)
  }

  companion object {
    const val TAG = "FmControl"
    const val FM_PKG = "com.android.fmradio"
    val MEDIA_PKGS = setOf("com.google.android.providers.media.module", "com.android.providers.media.module", "com.android.providers.media")

    @Volatile
    var instance: FmControlService? = null
      private set

    /** Called (on the main thread) when a person leaves the FM app's Radio Stations screen. */
    @Volatile
    var onStationListClosed: (() -> Unit)? = null

    /** Called when a person turns the FM radio on (true) or off (false) with its power button. */
    @Volatile
    var onUserPower: ((Boolean) -> Unit)? = null

    private const val OWN_CLICK_MS = 3_000L
  }
}
