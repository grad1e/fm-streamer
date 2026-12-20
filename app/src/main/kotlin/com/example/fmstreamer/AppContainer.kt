package com.example.fmstreamer

import android.app.Application
import android.content.Context
import com.example.fmstreamer.audio.LiveBuffer
import com.example.fmstreamer.data.EventLog
import com.example.fmstreamer.data.ListenLog
import com.example.fmstreamer.data.Settings
import com.example.fmstreamer.data.Stations
import com.example.fmstreamer.data.Users
import com.example.fmstreamer.radio.Antenna
import com.example.fmstreamer.radio.EngineConnection
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.PhoneNetwork
import com.example.fmstreamer.radio.RadioController
import com.example.fmstreamer.service.DataMeter
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.web.AudioStream
import com.example.fmstreamer.web.TailscaleNode
import com.example.fmstreamer.web.WebAssets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex

/** The app's long-lived objects, created once (manual dependency injection). */
class AppContainer(context: Context) {
  val settings = Settings(context)
  val stations = Stations(context)
  val log = EventLog(context)
  val listens = ListenLog(context, log)
  val users = Users(context, log)
  val antenna = Antenna(context)
  val battery = PhoneBattery(context)
  val network = PhoneNetwork(context)
  val dataMeter = DataMeter(context, network)
  val engine = EngineConnection(context)
  val live = LiveBuffer()
  val audio = AudioStream(live)
  val webAssets = WebAssets(context.assets)
  val radio = RadioController(engine, stations, settings, live, log)
  val tailscale = TailscaleNode(context, log)

  /** Held by a streaming run from start to the end of its teardown, so runs never overlap. */
  val runLock = Mutex()

  /** Written by the streaming service while it runs; read by the app screen and the web page. */
  val state = MutableStateFlow(StreamState(stations = stations.all.value))
}

class App : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
  }
}

val Context.appContainer: AppContainer get() = (applicationContext as App).container
