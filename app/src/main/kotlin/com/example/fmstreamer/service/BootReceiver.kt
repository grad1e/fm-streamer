package com.example.fmstreamer.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.fmstreamer.appContainer

/** Starts streaming after the phone boots (or after this app is updated), unless it was stopped. */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
      if (context.appContainer.settings.enabled) StreamService.start(context)
    }
  }
}
