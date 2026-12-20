package com.example.fmstreamer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.fmstreamer.ui.MainActivity
import com.example.fmstreamer.ui.listenersText

/**
 * The service's ongoing notification: what's wrong, or who's listening and to what.
 *
 * Shown on the lock screen with its words and as an icon in the status bar, so the owner sees
 * who is listening without unlocking the phone. It never makes a sound or buzzes: the channel has
 * none, and updates only change the words.
 */
class StreamNotification(private val context: Context) {
  private val manager = context.getSystemService(NotificationManager::class.java)

  init {
    // A channel's importance can't be raised once made, so the louder one gets a new id; the old
    // silent one goes away.
    manager.deleteNotificationChannel(OLD_CHANNEL)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, "Streaming", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "Who is listening, on the lock screen and in the status bar. No sound."
        setSound(null, null)
        enableVibration(false)
        setShowBadge(false)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
      },
    )
  }

  /**
   * [addresses]: the phone's Wi-Fi addresses (read off the main thread by the caller).
   * [who]: the open listens' names: the signed-in username, or the device on the home Wi-Fi.
   */
  fun build(state: StreamState, port: Int, addresses: List<String> = emptyList(), who: List<String> = emptyList()): Notification {
    val (title, text) = when {
      !state.engineConnected -> "Shizuku isn't running" to "Open Shizuku and start it to turn the radio on."
      !state.antenna -> "Earphones unplugged: plug them back in" to "The FM radio needs wired earphones as its antenna."
      state.listeners > 0 -> listeningTitle(state.listeners, who) to station(state)
      else -> "FM Streamer · ${listenersText(0)}" to addresses.joinToString("  ") { "http://$it:$port" }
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
      .setOnlyAlertOnce(true)
      .setShowWhen(false)
      .setVisibility(Notification.VISIBILITY_PUBLIC)
      .build()
  }

  fun show(state: StreamState, port: Int, addresses: List<String>, who: List<String>) =
    manager.notify(ID, build(state, port, addresses, who))

  /** "Asha listening", "Asha and Ravi listening", "Asha, Ravi and 1 more listening", or "2 listening". */
  private fun listeningTitle(count: Int, who: List<String>): String = when {
    who.isEmpty() -> listenersText(count)
    who.size == 1 -> "${who[0]} listening"
    who.size == 2 -> "${who[0]} and ${who[1]} listening"
    else -> "${who[0]}, ${who[1]} and ${who.size - 2} more listening"
  }

  /** "MANGO · 91.9" for what's playing; the saved name first, else what the station broadcasts. */
  private fun station(state: StreamState): String {
    val f = state.radio.frequency ?: return "Radio off"
    return listOfNotNull(state.stationName, "$f MHz").joinToString(" · ")
  }

  companion object {
    const val ID = 1
    private const val CHANNEL = "stream_listeners"
    private const val OLD_CHANNEL = "stream"
  }
}
