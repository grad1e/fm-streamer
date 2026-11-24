package com.example.fmstreamer.radio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Wired earphones in the 3.5 mm jack: the FM radio's antenna. */
class Antenna(context: Context) {
  private val audio = context.getSystemService(AudioManager::class.java)

  fun connected(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
  }

  /** [connected], now and on every plug or unplug. */
  fun changes(): Flow<Boolean> = callbackFlow {
    val callback = object : AudioDeviceCallback() {
      override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { trySend(connected()) }
      override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { trySend(connected()) }
    }
    trySend(connected())
    audio.registerAudioDeviceCallback(callback, null)
    awaitClose { audio.unregisterAudioDeviceCallback(callback) }
  }.distinctUntilChanged()
}
