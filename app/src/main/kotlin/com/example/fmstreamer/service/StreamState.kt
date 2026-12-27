package com.example.fmstreamer.service

import com.example.fmstreamer.audio.StreamFormat
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.RadioStatus

/** Everything the app screen, the notification and the web page show. */
data class StreamState(
  /** The streaming service is running. */
  val running: Boolean = false,
  /** The FM engine is connected through Shizuku (without it there's no radio). */
  val engineConnected: Boolean = false,
  /** Earphones (the antenna) are plugged in. */
  val antenna: Boolean = true,
  val radio: RadioStatus = RadioStatus(),
  /** False after Stop on the web page or idle-off. */
  val radioWanted: Boolean = true,
  /** Audio is reaching the encoder. */
  val live: Boolean = false,
  val listeners: Int = 0,
  /** The phone is on mobile data: the stream runs at [StreamController.MOBILE_BITRATE]. */
  val mobileData: Boolean = false,
  val stations: List<Station> = emptyList(),
  /** What the stream is encoded as; null until the encoder has started. */
  val format: StreamFormat? = null,
) {
  /** Name of the current station: the user's name for it, else what it broadcasts. */
  val stationName: String?
    get() = radio.frequency?.let { f -> stations.firstOrNull { it.f == f }?.name ?: radio.ps.ifEmpty { null } }

  /** Now-playing text, only while the radio is on. */
  val song: String? get() = radio.rt.takeIf { radio.on && it.isNotEmpty() }
}
