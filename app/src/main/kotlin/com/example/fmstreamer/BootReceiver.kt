package com.example.fmstreamer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts streaming after the phone boots (or after this app is updated). */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
      if (StreamService.isEnabled(context)) StreamService.start(context)
    }
  }
}
