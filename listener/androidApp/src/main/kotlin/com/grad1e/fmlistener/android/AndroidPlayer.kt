package com.grad1e.fmlistener.android

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.grad1e.fmlistener.data.AudioPlayer
import com.grad1e.fmlistener.data.NowPlaying
import com.grad1e.fmlistener.data.PlayState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The shared code's player on Android: a [MediaController] talking to [PlaybackService], which
 * owns ExoPlayer and keeps playing as a foreground service with the lock-screen controls.
 * The cookie is added by the service itself, so [play] ignores the headers.
 */
class AndroidPlayer(private val context: Context) : AudioPlayer {
  private val _state = MutableStateFlow(PlayState.Stopped)
  override val state: StateFlow<PlayState> = _state.asStateFlow()

  override val sound = PlayerSound()

  private var controller: MediaController? = null
  private var connecting = false
  private val waiting = mutableListOf<(MediaController) -> Unit>()

  internal var skipNext: () -> Unit = {}
  internal var skipPrevious: () -> Unit = {}

  override fun onSkip(next: () -> Unit, previous: () -> Unit) {
    skipNext = next
    skipPrevious = previous
  }

  override fun play(url: String, again: String, headers: Map<String, String>, now: NowPlaying) {
    _state.value = PlayState.Connecting
    withController { c ->
      c.setMediaItem(item(url, now))
      c.prepare()
      c.play()
    }
  }

  override fun show(now: NowPlaying) {
    val c = controller ?: return
    val current = c.currentMediaItem ?: return
    val uri = current.localConfiguration?.uri?.toString() ?: return
    if (current.mediaMetadata.title == now.title && current.mediaMetadata.artist == now.subtitle) return
    // Same URI: ExoPlayer updates the text and picture without reopening the stream.
    c.replaceMediaItem(0, item(uri, now))
  }

  override fun stop() {
    _state.value = PlayState.Stopped
    controller?.run {
      stop()
      clearMediaItems()
    }
  }

  private fun item(url: String, now: NowPlaying): MediaItem = MediaItem.Builder()
    .setMediaId("radio")
    .setUri(url)
    .setMimeType("audio/aac")
    .setMediaMetadata(
      MediaMetadata.Builder()
        .setTitle(now.title)
        .setArtist(now.subtitle)
        .setStation(now.title)
        .setArtworkUri(now.artUrl?.toUri())
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        .build(),
    )
    .build()

  private fun withController(block: (MediaController) -> Unit) {
    controller?.let { return block(it) }
    waiting += block
    if (connecting) return
    connecting = true
    val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
    val future = MediaController.Builder(context, token).buildAsync()
    future.addListener({
      connecting = false
      val c = runCatching { future.get() }.getOrNull() ?: run {
        waiting.clear()
        _state.value = PlayState.Stopped
        return@addListener
      }
      controller = c
      c.addListener(object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update(player)
      })
      waiting.toList().also { waiting.clear() }.forEach { it(c) }
      update(c)
    }, ContextCompat.getMainExecutor(context))
  }

  private fun update(p: Player) {
    _state.value = when {
      !p.playWhenReady || p.mediaItemCount == 0 -> PlayState.Stopped
      p.isPlaying -> PlayState.Playing
      else -> PlayState.Connecting
    }
  }
}
