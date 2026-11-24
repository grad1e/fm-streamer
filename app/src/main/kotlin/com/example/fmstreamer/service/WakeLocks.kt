package com.example.fmstreamer.service

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log

/** Keeps the CPU and Wi-Fi awake while the radio is on, so the screen can be off. */
class WakeLocks(context: Context) {
  private val cpu = context.getSystemService(PowerManager::class.java)
    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply { setReferenceCounted(false) }

  @Suppress("DEPRECATION") // the only Wi-Fi mode that applies with the screen off
  private val wifi = context.getSystemService(WifiManager::class.java)
    .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, TAG).apply { setReferenceCounted(false) }

  fun hold(on: Boolean) {
    runCatching {
      if (on) {
        cpu.acquire()
        wifi.acquire()
      } else {
        if (cpu.isHeld) cpu.release()
        if (wifi.isHeld) wifi.release()
      }
    }.onFailure { Log.w(TAG, "locks", it) }
  }

  private companion object {
    const val TAG = "fmstreamer:radio"
  }
}
