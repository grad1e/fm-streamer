package com.grad1e.fmlistener.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grad1e.fmlistener.data.ListenerModel
import com.grad1e.fmlistener.data.Screen

/** The whole app. [hinge]: set while a foldable is half open with a horizontal fold. */
@Composable
fun ListenerApp(model: ListenerModel, hinge: Hinge? = null) {
  LifecycleStartEffect(model) {
    model.visible.value = true
    onStopOrDispose { model.visible.value = false }
  }
  BoardTheme {
    Box(Modifier.fillMaxSize().background(Board.board).windowInsetsPadding(WindowInsets.safeDrawing)) {
      val screen by model.screen.collectAsStateWithLifecycle()
      when (screen) {
        Screen.Setup -> {
          val setup by model.setup.collectAsStateWithLifecycle()
          val address by model.address.collectAsStateWithLifecycle()
          SetupScreen(setup, address, model::submitAddress, model::signIn, model::changeRadio)
        }
        Screen.Board -> Board(model, hinge)
      }
    }
  }
}

@Composable
private fun Board(model: ListenerModel, hinge: Hinge?) {
  val status by model.status.collectAsStateWithLifecycle()
  val reachable by model.reachable.collectAsStateWithLifecycle()
  val play by model.playState.collectAsStateWithLifecycle()
  val busy by model.busy.collectAsStateWithLifecycle()
  val changing by model.changing.collectAsStateWithLifecycle()
  val note by model.note.collectAsStateWithLifecycle()
  var preview by remember { mutableStateOf<String?>(null) }
  val actions = remember(model) {
    BoardActions(
      onPlay = model::play,
      onStop = model::stop,
      onTune = model::tune,
      onPrevious = model::previous,
      onNext = model::next,
      onPreview = { preview = it },
      onChangeRadio = model::changeRadio,
    )
  }
  val levelling by model.levelling.collectAsStateWithLifecycle()
  val visual by model.visual.collectAsStateWithLifecycle()
  val motion = rememberLiveMotion(model.sound, play)
  val sound = motion?.let { SoundUi(levelling, visual, it, model::setLevelling, model::setVisual) }
  BoardScreen(BoardState(status, reachable, play, busy, changing, note, preview), actions, hinge, sound)
}
