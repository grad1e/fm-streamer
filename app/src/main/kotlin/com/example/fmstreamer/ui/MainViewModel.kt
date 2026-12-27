package com.example.fmstreamer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fmstreamer.appContainer
import com.example.fmstreamer.data.Listen
import com.example.fmstreamer.data.Person
import com.example.fmstreamer.data.Station
import com.example.fmstreamer.radio.FoundStation
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.radio.ShizukuStatus
import com.example.fmstreamer.service.StreamService
import com.example.fmstreamer.service.DataUse
import com.example.fmstreamer.service.DayData
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.web.TailnetStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Results of the last station scan in the editor. */
sealed interface ScanState {
  data object Idle : ScanState
  data object Scanning : ScanState
  data class Done(val found: List<FoundStation>) : ScanState
}

/** The Tailscale button's state: working on it, or the last failure. */
data class TailnetAction(val busy: Boolean = false, val error: String? = null)

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application.appContainer

  /**
   * The streaming state without the sound level and signal strength, which the screen never shows and which
   * change every few seconds: keeping it would recompose the whole screen each time.
   */
  val stream: StateFlow<StreamState> = app.state
    .map { it.copy(radio = it.radio.copy(rms = 0.0, signalDbm = null)) }
    .distinctUntilChanged()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.state.value.let { it.copy(radio = it.radio.copy(rms = 0.0, signalDbm = null)) })
  val stations: StateFlow<List<Station>> = app.stations.all
  val log: StateFlow<List<String>> = app.log.recent
  val listens: StateFlow<List<Listen>> = app.listens.all
  val port: StateFlow<Int> = app.settings.port

  /** The app's own Tailscale node. */
  val tailnet: StateFlow<TailnetStatus> = app.tailscale.status

  private val _tailnetAction = MutableStateFlow(TailnetAction())
  /** A sign-in or sign-out in progress, or why the last one failed. */
  val tailnetAction: StateFlow<TailnetAction> = _tailnetAction.asStateFlow()

  /** Starts a Tailscale sign-in; [open] gets the sign-in page to show in a browser. */
  fun signIn(open: (String) -> Unit) = tailnetAction("Couldn't start signing in") {
    app.tailscale.signIn().map(open)
  }

  fun signOut() = tailnetAction("Couldn't sign out") { app.tailscale.signOut() }

  private fun tailnetAction(failure: String, block: suspend () -> Result<Unit>) {
    if (_tailnetAction.value.busy) return
    _tailnetAction.value = TailnetAction(busy = true)
    viewModelScope.launch {
      val error = block().exceptionOrNull()
      _tailnetAction.value = TailnetAction(error = error?.let { "$failure: ${it.message}" })
    }
  }

  /** Shizuku has no change callbacks for install/start, so check it every couple of seconds. */
  val shizuku: StateFlow<ShizukuStatus> = flow {
    while (true) {
      emit(app.engine.status())
      delay(2_000)
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.engine.status())

  /** The phone's battery, re-read every 30 s while the screen is visible (a binder call, so on IO). */
  val battery: StateFlow<PhoneBattery.Reading?> = flow {
    while (true) {
      emit(withContext(Dispatchers.IO) { app.battery.read() })
      delay(30_000)
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

  /** The current time, ticking every 30 s, for live durations and today's date. */
  val now: StateFlow<Long> = flow {
    while (true) {
      emit(System.currentTimeMillis())
      delay(30_000)
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), System.currentTimeMillis())

  /** The app's network use: speed now and today's totals (zero on a new day until it streams). */
  val dataUse: StateFlow<DataUse> = combine(app.dataMeter.use, now) { use, _ -> use.forToday() }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.dataMeter.use.value.forToday())

  /** Data use per day (yyyy-MM-dd) for the Listening calendar, today's running totals included. */
  val dataDays: StateFlow<Map<String, DayData>> = app.dataMeter.days

  /** The phone's Wi-Fi addresses, where the page is on the home network (none on mobile data). */
  val addresses: StateFlow<List<String>> = app.network.wifiAddresses()
    .map { list -> list.mapNotNull { it.hostAddress } }
    .flowOn(Dispatchers.IO)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  /** Earphones (the antenna) plugged in, whether or not streaming runs. */
  val earphones: StateFlow<Boolean> = app.antenna.changes()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.antenna.connected())

  private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
  val scan: StateFlow<ScanState> = _scan.asStateFlow()

  fun startStreaming() = StreamService.start(getApplication())
  fun stopStreaming() = StreamService.stop(getApplication())
  fun setPort(port: Int) = app.settings.setPort(port)

  val publicAddress: StateFlow<String> = app.settings.publicAddress

  fun setPublicAddress(address: String) = app.settings.setPublicAddress(address)

  /** The people who may listen from the internet. */
  val people: StateFlow<List<Person>> = app.users.people

  private val _usersAction = MutableStateFlow(UsersAction())
  /** Adding someone or giving a new password: in progress, why it failed, or the details to send. */
  val usersAction: StateFlow<UsersAction> = _usersAction.asStateFlow()

  fun addUser(name: String, password: String) = usersAction { app.users.add(name, password) ?: Credentials(name.trim(), password) }

  fun newPassword(id: String, name: String, password: String) = usersAction { app.users.setPassword(id, password) ?: Credentials(name, password) }

  /** Removing writes the people file, so off the main thread. */
  fun removeUser(id: String) {
    viewModelScope.launch(Dispatchers.IO) { app.users.remove(id) }
  }

  /** The details were sent (or not needed): forget the password shown. */
  fun doneSending() = _usersAction.update { it.copy(toSend = null) }

  /** [block] returns why it failed (a String) or the details to send. Hashing and saving run off the main thread. */
  private fun usersAction(block: suspend () -> Any) {
    if (_usersAction.value.busy) return
    _usersAction.update { it.copy(busy = true, error = null) }
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { block() }
      _usersAction.value = when (result) {
        is Credentials -> UsersAction(toSend = result)
        else -> _usersAction.value.copy(busy = false, error = result.toString())
      }
    }
  }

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
