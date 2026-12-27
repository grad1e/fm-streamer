package com.grad1e.fmlistener.data

import com.grad1e.fmlistener.audio.SoundTools
import kotlinx.coroutines.flow.StateFlow

enum class PlayState {
  /** Not listening. */
  Stopped,

  /** Wants to listen, no sound yet (starting, or reconnecting after a drop). */
  Connecting,

  /** Sound is coming out. */
  Playing,
}

/** What the lock screen and the notification show. */
data class NowPlaying(val title: String, val subtitle: String, val artUrl: String?)

/**
 * The platform's audio player, kept playing in the background with lock-screen controls:
 * Media3 in a media service on Android, AVPlayer on iOS.
 *
 * It reconnects by itself when the stream drops (the radio phone ends a stream when it switches
 * between Wi-Fi and mobile data), until [stop] or a pause from the lock screen.
 */
interface AudioPlayer {
  val state: StateFlow<PlayState>

  /** Volume levelling and live levels. Null where the player can't touch the sound (iOS). */
  val sound: SoundTools? get() = null

  /** Starts [url]. After a drop it reopens [again] (the plain stream, not a station-change mark). */
  fun play(url: String, again: String, headers: Map<String, String>, now: NowPlaying)

  /** Updates the lock-screen text and picture while playing. */
  fun show(now: NowPlaying)

  fun stop()

  /** Next and previous from the lock screen, headphones or a car. */
  fun onSkip(next: () -> Unit, previous: () -> Unit)
}
