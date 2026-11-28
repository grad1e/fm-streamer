package com.example.fmstreamer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fmstreamer.appContainer
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.FoundStation
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.service.StreamService
import com.example.fmstreamer.service.StreamState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Results of the last station scan in the editor. */
sealed interface ScanState {
  data object Idle : ScanState
  data object Scanning : ScanState
  data class Done(val found: List<FoundStation>) : ScanState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application.appContainer

  val stream: StateFlow<StreamState> = app.state
  val stations: StateFlow<List<Station>> = app.stations.all
  val log: StateFlow<List<String>> = app.log.recent
  val listens: StateFlow<List<Listen>> = app.listens.all
  val port: StateFlow<Int> = app.settings.port

  /** Shizuku has no change callbacks for install/start, so check it every couple of seconds. */
  val shizuku: StateFlow<ShizukuStatus> = flow {
    while (true) {
      emit(app.engine.status())
      delay(2_000)
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.engine.status())

  /** Earphones (the antenna) plugged in, whether or not streaming runs. */
  val earphones: StateFlow<Boolean> = app.antenna.changes()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.antenna.connected())

  private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
  val scan: StateFlow<ScanState> = _scan.asStateFlow()

  fun startStreaming() = StreamService.start(getApplication())
  fun stopStreaming() = StreamService.stop(getApplication())
  fun setPort(port: Int) = app.settings.setPort(port)

  fun allowShizuku() = app.engine.requestPermission()
  fun retryShizuku() { app.engine.bindIfNeeded() }

  fun addStation(f: String) = app.stations.add(f)
  fun removeStation(f: String) = app.stations.remove(f)
  fun moveStation(f: String, delta: Int) = app.stations.move(f, delta)
  fun renameStation(f: String, label: String) = app.stations.rename(f, label)

  fun scan() {
    if (_scan.value == ScanState.Scanning) return
    _scan.value = ScanState.Scanning
    viewModelScope.launch { _scan.value = ScanState.Done(app.radio.scan()) }
  }
}
