package com.example.fmstreamer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.fmstreamer.ui.MainActivity
import com.example.fmstreamer.ui.listenersText

/** The service's ongoing notification: what's wrong, or who's listening and where. */
class StreamNotification(private val context: Context) {
  private val manager = context.getSystemService(NotificationManager::class.java)

  init {
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Streaming", NotificationManager.IMPORTANCE_LOW))
  }

  /** [addresses]: the phone's Wi-Fi addresses (read off the main thread by the caller). */
  fun build(state: StreamState, port: Int, addresses: List<String> = emptyList()): Notification {
    val (title, text) = when {
      !state.engineConnected -> "Shizuku isn't running" to "Open Shizuku and start it to turn the radio on."
      !state.antenna -> "Earphones unplugged: plug them back in" to "The FM radio needs wired earphones as its antenna."
      else -> "FM Streamer · ${listenersText(state.listeners)}" to addresses.joinToString("  ") { "http://$it:$port" }
    }
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val stop = PendingIntent.getService(
      context, 1, Intent(context, StreamService::class.java).setAction(StreamService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
    )
    return Notification.Builder(context, CHANNEL)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle(title)
      .setContentText(text)
      .setContentIntent(open)
      .addAction(Notification.Action.Builder(null, "Stop streaming", stop).build())
      .setOngoing(true)
      .build()
  }

  fun show(state: StreamState, port: Int, addresses: List<String>) = manager.notify(ID, build(state, port, addresses))

  companion object {
    const val ID = 1
    private const val CHANNEL = "stream"
  }
}
