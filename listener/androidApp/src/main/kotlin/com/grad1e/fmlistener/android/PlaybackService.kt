package com.grad1e.fmlistener.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Plays the radio as a foreground media service, so Android doesn't cut it off after a while the
 * way it does a browser tab in the background:
 * - ExoPlayer holds a Wi-Fi and CPU wake lock while playing ([C.WAKE_MODE_NETWORK]);
 * - Media3 shows the playing notification and lock-screen controls;
 * - a drop (network change, the radio phone restarting the stream) reconnects after 2 s;
 * - pause stops the stream, and play opens it fresh, so it never plays old buffered audio;
 * - next and previous ask the radio for the next saved station;
 * - the sound passes through [PlayerSound] for volume levelling and the live visuals.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
  private var session: MediaSession? = null
  private val handler = Handler(Looper.getMainLooper())
  private val app get() = application as ListenerApplication

  override fun onCreate() {
    super.onCreate()
    val http = DefaultHttpDataSource.Factory()
      .setUserAgent(app.userAgent)
      .setConnectTimeoutMs(10_000)
      .setReadTimeoutMs(12_000)
      .setAllowCrossProtocolRedirects(true)
    // The sign-in cookie, read fresh for each request (the stream and the lock-screen picture).
    val withCookie = ResolvingDataSource.Factory(http) { spec -> spec.withAdditionalHeaders(app.session.headers()) }

    val exo = ExoPlayer.Builder(this, app.player.sound.renderers(this))
      .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(withCookie))
      .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
      .setHandleAudioBecomingNoisy(true)
      .setWakeMode(C.WAKE_MODE_NETWORK)
      .build()
    exo.addListener(Reconnect(exo))
    app.player.sound.position = { exo.currentPosition }

    val open = PendingIntent.getActivity(
      this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
    )
    session = MediaSession.Builder(this, RadioPlayer(exo))
      .setSessionActivity(open)
      .setBitmapLoader(CacheBitmapLoader(DataSourceBitmapLoader.Builder(this).setDataSourceFactory(withCookie).build()))
      .build()
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    app.player.sound.position = null
    session?.run {
      player.release()
      release()
    }
    session = null
    super.onDestroy()
  }

  /** The stream without a station-change mark: what to open after a drop or a pause. */
  private fun Player.reopenFresh() {
    val item = currentMediaItem ?: return
    val uri = item.localConfiguration?.uri ?: return
    val plain = uri.buildUpon().clearQuery().build()
    if (plain != uri) replaceMediaItem(0, item.buildUpon().setUri(plain).build())
    prepare()
  }

  private inner class Reconnect(private val exo: ExoPlayer) : Player.Listener {
    private val retry = Runnable { if (exo.playWhenReady && exo.mediaItemCount > 0) exo.reopenFresh() }

    override fun onPlayerError(error: PlaybackException) = later()

    override fun onPlaybackStateChanged(state: Int) {
      if (state == Player.STATE_ENDED) later()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
      handler.removeCallbacks(retry)
      // A pause (lock screen, headphones unplugged) drops the stream; play opens it fresh.
      if (!playWhenReady && exo.playbackState != Player.STATE_IDLE) exo.stop()
    }

    private fun later() {
      if (!exo.playWhenReady) return
      handler.removeCallbacks(retry)
      handler.postDelayed(retry, 2_000)
    }
  }

  /** Adds next and previous (always offered: they change the radio's station) and fresh play. */
  private inner class RadioPlayer(private val exo: ExoPlayer) : ForwardingPlayer(exo) {
    private val skips = Player.Commands.Builder()
      .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
      .build()

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(skips).build()

    override fun isCommandAvailable(command: Int): Boolean = skips.contains(command) || super.isCommandAvailable(command)

    override fun seekToNext() = next()
    override fun seekToNextMediaItem() = next()
    override fun seekToPrevious() = previous()
    override fun seekToPreviousMediaItem() = previous()

    override fun play() {
      if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) exo.reopenFresh()
      super.play()
    }

    private fun next() = app.player.skipNext()
    private fun previous() = app.player.skipPrevious()
  }
}
