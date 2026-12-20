package com.grad1e.fmlistener

import com.grad1e.fmlistener.data.AudioPlayer
import com.grad1e.fmlistener.data.NowPlaying
import com.grad1e.fmlistener.data.PlayState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.AVURLAssetHTTPCookiesKey
import platform.AVFoundation.currentItem
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.timeControlStatus
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyIsLiveStream
import platform.MediaPlayer.MPNowPlayingPlaybackStatePaused
import platform.MediaPlayer.MPNowPlayingPlaybackStatePlaying
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * The shared code's player on iOS: AVPlayer with a background audio session, the lock-screen
 * "Now Playing" card, and its play, pause, next and previous buttons.
 *
 * - Pause stops the stream; play opens it fresh, so it never plays old buffered audio.
 * - A stall of 12 s, a failed stream, or the stream ending reconnects to the plain stream.
 * - A phone call pauses it; it reconnects when the call ends.
 */
@OptIn(ExperimentalForeignApi::class)
class IosPlayer(private val scope: CoroutineScope) : AudioPlayer {
  private val _state = MutableStateFlow(PlayState.Stopped)
  override val state: StateFlow<PlayState> = _state.asStateFlow()

  private val player = AVPlayer()
  private var again: String? = null
  private var headers: Map<String, String> = emptyMap()
  private var now: NowPlaying? = null
  private var artFor: String? = null
  private var art: MPMediaItemArtwork? = null
  private var interrupted = false
  private var watch: Job? = null
  private var skipNext: () -> Unit = {}
  private var skipPrevious: () -> Unit = {}

  init {
    remoteCommands()
    NSNotificationCenter.defaultCenter.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { note ->
      val type = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedIntegerValue
      if (type == AVAudioSessionInterruptionTypeBegan) {
        interrupted = true
      } else {
        interrupted = false
        if (_state.value != PlayState.Stopped) again?.let(::open)
      }
    }
  }

  override fun onSkip(next: () -> Unit, previous: () -> Unit) {
    skipNext = next
    skipPrevious = previous
  }

  override fun play(url: String, again: String, headers: Map<String, String>, now: NowPlaying) {
    this.again = again
    this.headers = headers
    _state.value = PlayState.Connecting
    activateSession()
    open(url)
    show(now)
    watch()
  }

  override fun show(now: NowPlaying) {
    this.now = now
    publish()
    val url = now.artUrl ?: return
    if (url == artFor) return
    artFor = url
    loadArt(url)
  }

  override fun stop() {
    _state.value = PlayState.Stopped
    watch?.cancel()
    player.pause()
    player.replaceCurrentItemWithPlayerItem(null)
    publish()
  }

  /** Play from the lock screen or headphones: the plain stream, opened fresh. */
  private fun resume() {
    val url = again ?: return
    _state.value = PlayState.Connecting
    activateSession()
    open(url)
    publish()
    watch()
  }

  private fun open(url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    val asset = AVURLAsset(nsUrl, options = mapOf<Any?, Any?>(AVURLAssetHTTPCookiesKey to cookies(nsUrl)))
    player.replaceCurrentItemWithPlayerItem(AVPlayerItem(asset = asset))
    player.play()
  }

  /** Watches for sound: Playing once it flows, reconnects when it has stopped for 12 s or failed. */
  private fun watch() {
    watch?.cancel()
    watch = scope.launch {
      var quietFor = 0
      while (isActive && _state.value != PlayState.Stopped) {
        delay(1_000)
        if (interrupted) continue
        val playing = player.timeControlStatus == AVPlayerTimeControlStatusPlaying
        val failed = player.currentItem?.status == AVPlayerItemStatusFailed
        if (playing) {
          quietFor = 0
          if (_state.value != PlayState.Playing) {
            _state.value = PlayState.Playing
            publish()
          }
          continue
        }
        if (_state.value == PlayState.Playing) _state.value = PlayState.Connecting
        quietFor++
        if (failed && quietFor >= 2 || quietFor >= 12) {
          quietFor = 0
          again?.let(::open)
        }
      }
    }
  }

  private fun activateSession() {
    val session = AVAudioSession.sharedInstance()
    session.setCategory(AVAudioSessionCategoryPlayback, null)
    session.setActive(true, null)
  }

  /** The `session` cookie, as AVPlayer wants it (it ignores plain headers). */
  private fun cookies(url: NSURL): List<NSHTTPCookie> {
    val value = headers["Cookie"]?.substringAfter("session=", "")?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val cookie = NSHTTPCookie.cookieWithProperties(
      mapOf<Any?, Any?>(
        NSHTTPCookieName to "session",
        NSHTTPCookieValue to value,
        NSHTTPCookieDomain to (url.host ?: ""),
        NSHTTPCookiePath to "/",
      ),
    ) ?: return emptyList()
    return listOf(cookie)
  }

  private fun publish() {
    val center = MPNowPlayingInfoCenter.defaultCenter()
    val n = now
    if (n == null) {
      center.nowPlayingInfo = null
      return
    }
    val info = mutableMapOf<Any?, Any?>(
      MPMediaItemPropertyTitle to n.title,
      MPMediaItemPropertyArtist to n.subtitle,
      MPNowPlayingInfoPropertyIsLiveStream to true,
    )
    art?.let { info[MPMediaItemPropertyArtwork] = it }
    center.nowPlayingInfo = info
    center.playbackState = if (_state.value == PlayState.Stopped) MPNowPlayingPlaybackStatePaused else MPNowPlayingPlaybackStatePlaying
  }

  private fun loadArt(url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    val request = NSMutableURLRequest.requestWithURL(nsUrl)
    headers.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
    NSURLSession.sharedSession.dataTaskWithRequest(request) { data, _, _ ->
      val image = data?.let { UIImage.imageWithData(it) } ?: return@dataTaskWithRequest
      dispatch_async(dispatch_get_main_queue()) {
        if (artFor != url) return@dispatch_async
        art = MPMediaItemArtwork(boundsSize = image.size.useContents { platform.CoreGraphics.CGSizeMake(width, height) }) { _ -> image }
        publish()
      }
    }.resume()
  }

  private fun remoteCommands() {
    val c = MPRemoteCommandCenter.sharedCommandCenter()
    c.playCommand.addTargetWithHandler { _ ->
      resume()
      MPRemoteCommandHandlerStatusSuccess
    }
    // Pause keeps the card (stop() leaves the text), so play can start it again from the lock screen.
    c.pauseCommand.addTargetWithHandler { _ ->
      stop()
      MPRemoteCommandHandlerStatusSuccess
    }
    c.togglePlayPauseCommand.addTargetWithHandler { _ ->
      if (_state.value == PlayState.Stopped) resume() else stop()
      MPRemoteCommandHandlerStatusSuccess
    }
    c.nextTrackCommand.addTargetWithHandler { _ ->
      skipNext()
      MPRemoteCommandHandlerStatusSuccess
    }
    c.previousTrackCommand.addTargetWithHandler { _ ->
      skipPrevious()
      MPRemoteCommandHandlerStatusSuccess
    }
  }
}
