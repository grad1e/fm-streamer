package com.grad1e.fmlistener.data

import com.grad1e.fmlistener.audio.Levelling
import com.grad1e.fmlistener.audio.SoundTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class Screen { Setup, Board }

/** The live picture of the sound. */
enum class Visual { Off, Bars, Meters, Strips }

enum class SetupStep { Address, SignIn }

data class SetupState(
  val step: SetupStep = SetupStep.Address,
  val busy: Boolean = false,
  val error: String? = null,
)

/**
 * Everything the screens show and do. One per app run; [scope] is owned by the platform's app
 * object, so playing and the lock-screen text keep going with no screen open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenerModel(
  private val session: Session,
  private val api: RadioApi,
  private val player: AudioPlayer,
  private val scope: CoroutineScope,
) {
  private val _screen = MutableStateFlow(if (session.address.value == null) Screen.Setup else Screen.Board)
  val screen: StateFlow<Screen> = _screen.asStateFlow()

  private val _setup = MutableStateFlow(SetupState())
  val setup: StateFlow<SetupState> = _setup.asStateFlow()

  private val _status = MutableStateFlow<Status?>(null)

  /** The radio's last answer. Null before the first one. */
  val status: StateFlow<Status?> = _status.asStateFlow()

  private val _reachable = MutableStateFlow(true)
  val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

  private val _changing = MutableStateFlow<String?>(null)

  /** The frequency being tuned to, while a station change runs. */
  val changing: StateFlow<String?> = _changing.asStateFlow()

  private val _note = MutableStateFlow<String?>(null)

  /** A short message after something the person did ("Stopped here…"). */
  val note: StateFlow<String?> = _note.asStateFlow()

  private val _busy = MutableStateFlow(false)

  /** True while the radio is being turned on or off. */
  val busy: StateFlow<Boolean> = _busy.asStateFlow()

  val playState: StateFlow<PlayState> = player.state

  /** Null where the player can't level or measure the sound (iOS): hide both settings then. */
  val sound: SoundTools? = player.sound

  private val _levelling = MutableStateFlow(Levelling.entries.find { it.name == session.choice(LEVELLING) } ?: Levelling.Light)
  val levelling: StateFlow<Levelling> = _levelling.asStateFlow()

  private val _visual = MutableStateFlow(Visual.entries.find { it.name == session.choice(VISUAL) } ?: Visual.Bars)
  val visual: StateFlow<Visual> = _visual.asStateFlow()

  /** Set by the screen: polls while it's showing, or while playing. */
  val visible = MutableStateFlow(false)

  private var noteJob: Job? = null

  init {
    sound?.levelling = _levelling.value
    player.onSkip(next = ::next, previous = ::previous)

    scope.launch {
      combine(_screen, visible, player.state) { s, v, p -> s == Screen.Board && (v || p != PlayState.Stopped) }
        .distinctUntilChanged()
        .collectLatest { active ->
          while (active) {
            refresh()
            delay(POLL_MS)
          }
        }
    }

    // Keep the lock screen's station and song current.
    scope.launch {
      combine(_status, player.state) { s, p -> if (p == PlayState.Stopped) null else nowPlaying(s) }
        .distinctUntilChanged()
        .collect { now -> if (now != null) player.show(now) }
    }
  }

  val address: StateFlow<String?> = session.address

  /** Takes effect at once, also while playing. */
  fun setLevelling(to: Levelling) {
    session.saveChoice(LEVELLING, to.name)
    sound?.levelling = to
    _levelling.value = to
  }

  fun setVisual(to: Visual) {
    session.saveChoice(VISUAL, to.name)
    _visual.value = to
  }

  // --- setting up -------------------------------------------------------------------------

  fun submitAddress(typed: String) {
    val base = Session.normalize(typed) ?: return setError("Type the radio's address, like radio.example.com")
    scope.launch {
      _setup.value = SetupState(SetupStep.Address, busy = true)
      when (api.reach(base)) {
        Reach.Open -> {
          session.save(base)
          _setup.value = SetupState()
          showBoard()
        }
        Reach.NeedsSignIn -> {
          session.save(base)
          _setup.value = SetupState(SetupStep.SignIn)
        }
        Reach.Unreachable -> _setup.value = SetupState(SetupStep.Address, error = "Can't reach the radio at that address. Check it and your internet.")
      }
    }
  }

  fun signIn(name: String, password: String) {
    if (name.isBlank() || password.isEmpty()) return setError("Type your username and password.")
    scope.launch {
      _setup.value = _setup.value.copy(busy = true, error = null)
      when (val r = api.signIn(session.base(), name.trim(), password)) {
        SignIn.Done -> {
          _setup.value = SetupState()
          showBoard()
        }
        SignIn.Wrong -> setError("Wrong username or password.")
        is SignIn.Wait -> setError("Too many tries. Please wait ${r.minutes} minutes and try again.")
        SignIn.Failed -> setError("Can't reach the radio. Check your internet and try again.")
      }
    }
  }

  /** Back to typing the address (from the sign-in step, or "Change radio" on the board). */
  fun changeRadio() {
    player.stop()
    session.forget()
    _status.value = null
    _setup.value = SetupState()
    _screen.value = Screen.Setup
  }

  /** System Back. On the sign-in step it goes back to the address; returns false to let the app close. */
  fun back(): Boolean {
    if (_screen.value != Screen.Setup || _setup.value.step != SetupStep.SignIn) return false
    changeRadio()
    return true
  }

  private fun setError(message: String) {
    _setup.value = _setup.value.copy(busy = false, error = message)
  }

  private fun showBoard() {
    _status.value = null
    _reachable.value = true
    _screen.value = Screen.Board
  }

  // --- listening ----------------------------------------------------------------------------

  fun play() {
    if (_busy.value) return
    scope.launch {
      if (_status.value?.radioWanted == false) {
        _busy.value = true
        say("Turning the radio on…")
        api.command("/radio/on")
        _busy.value = false
      }
      start(null)
      say(null)
    }
  }

  /** Stops here, and turns the radio off too unless someone else is listening. */
  fun stop() {
    if (_busy.value) return
    player.stop()
    scope.launch {
      _busy.value = true
      say("Turning the radio off…")
      val r = guarded { api.command("/radio/off") }
      _busy.value = false
      refresh()
      say(
        when {
          r == null -> "Stopped here."
          r.others > 0 -> "Stopped here. Someone else is still listening, so the radio stays on."
          r.ok -> "The radio is off. Tap the big button to turn it on."
          else -> "Stopped here."
        },
      )
    }
  }

  fun tune(frequency: String) = change("/tune?f=$frequency", frequency)

  fun next() = change("/next", null)

  fun previous() = change("/prev", null)

  private fun change(path: String, frequency: String?) {
    if (_changing.value != null) return
    _changing.value = frequency ?: ""
    scope.launch {
      val r = guarded { api.command(path) }
      if (r == null || !r.ok) {
        say("Could not change the station. Please try again.")
      } else if (player.state.value != PlayState.Stopped) {
        start(r.mark)
      }
      refresh()
      _changing.value = null
    }
  }

  private fun start(mark: Long?) {
    player.play(session.streamUrl(mark), session.streamUrl(), session.headers(), nowPlaying(_status.value))
  }

  private suspend fun refresh() {
    val s = guarded { api.status() }
    _reachable.value = s != null
    if (s != null) _status.value = s
  }

  /** Runs a call; if the radio wants a new sign-in, goes back to the sign-in step. */
  private suspend fun <T> guarded(block: suspend () -> T?): T? = try {
    block()
  } catch (_: SignedOut) {
    player.stop()
    session.saveCookie(null)
    _setup.value = SetupState(SetupStep.SignIn, error = "Please sign in again.")
    _screen.value = Screen.Setup
    null
  }

  private fun say(message: String?) {
    noteJob?.cancel()
    _note.value = message
    if (message != null && !message.endsWith("…")) {
      noteJob = scope.launch {
        delay(NOTE_MS)
        _note.value = null
      }
    }
  }

  private fun nowPlaying(s: Status?): NowPlaying {
    val f = s?.frequency
    return NowPlaying(
      title = s?.station?.takeIf { it.isNotBlank() } ?: f?.let { "FM $it" } ?: "FM Radio",
      subtitle = s?.song?.takeIf { it.isNotBlank() } ?: f?.let { "$it MHz" } ?: "",
      artUrl = f?.let(session::artUrl),
    )
  }

  companion object {
    private const val LEVELLING = "levelling"
    private const val VISUAL = "visual"
    private const val POLL_MS = 5_000L
    private const val NOTE_MS = 8_000L
  }
}
