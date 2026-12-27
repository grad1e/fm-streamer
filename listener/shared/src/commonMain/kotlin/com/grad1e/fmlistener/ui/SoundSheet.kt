package com.grad1e.fmlistener.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.grad1e.fmlistener.audio.Levelling
import com.grad1e.fmlistener.data.PlayState
import com.grad1e.fmlistener.data.Visual

/** The sound settings and the live picture. Null on a phone whose player can't do either (iOS). */
class SoundUi(
  val levelling: Levelling,
  val visual: Visual,
  val motion: LiveMotion,
  val onLevelling: (Levelling) -> Unit,
  val onVisual: (Visual) -> Unit,
)

private val Levelling.words: String
  get() = when (this) {
    Levelling.Off -> "Plays each station exactly as it is sent."
    Levelling.Light -> "Softens sudden loud parts. Music keeps most of its ups and downs."
    Levelling.Medium -> "Brings quiet talk up and loud ads down. Good for everyday listening."
    Levelling.Heavy -> "Keeps everything at nearly the same loudness. Good at night or in a noisy room. Music can sound flatter."
  }

private val Visual.short: String
  get() = when (this) {
    Visual.Off -> "Off"
    Visual.Bars -> "Bars"
    Visual.Meters -> "Needles"
    Visual.Strips -> "Strips"
  }

/** Volume levelling and the live visual. A choice works at once and the sheet stays open to compare. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundSheet(sound: SoundUi, play: PlayState, onDismiss: () -> Unit) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = Board.tile,
    contentColor = Board.ink,
  ) {
    // Two to a row when the phone's text is large, so no word is cut.
    val across = if (LocalDensity.current.fontScale > 1.3f) 2 else 4
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
      Text("SOUND AND VISUALS", style = cond(18, spacing = 0.14f), modifier = Modifier.padding(bottom = 16.dp).semantics { heading() })

      Text("Volume levelling", style = body(16, Board.ink))
      Text("Evens out quiet talk and loud ads.", style = body(15), modifier = Modifier.padding(bottom = 10.dp))
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Board.board).selectableGroup()) {
        Levelling.entries.chunked(across).forEach { row ->
          Row(Modifier.fillMaxWidth()) { row.forEach { l -> LevellingChoice(l, l == sound.levelling) { sound.onLevelling(l) } } }
        }
      }
      // Room for the longest, so the sheet doesn't jump between choices.
      Text(sound.levelling.words, style = body(15), minLines = 3, modifier = Modifier.padding(top = 10.dp))

      Text("Visual", style = body(16, Board.ink), modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
      Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Visual.Bars, Visual.Meters, Visual.Strips, Visual.Off).chunked(across).forEach { row ->
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { v -> VisualChoice(v, v == sound.visual, sound.motion, play) { sound.onVisual(v) } }
          }
        }
      }
      if (sound.motion.still) {
        Text("The visuals stay still because animations are turned off on this phone.", style = body(15), modifier = Modifier.padding(top = 12.dp))
      }
    }
  }
}

@Composable
private fun RowScope.LevellingChoice(levelling: Levelling, chosen: Boolean, onClick: () -> Unit) {
  Box(
    Modifier
      .weight(1f)
      .heightIn(min = 48.dp)
      .clip(RoundedCornerShape(8.dp))
      .background(if (chosen) Board.brand else Color.Transparent)
      .selectable(chosen, role = Role.RadioButton, onClick = onClick)
      .semantics { contentDescription = "${levelling.name}. ${levelling.words}" },
    contentAlignment = Alignment.Center,
  ) {
    Text(levelling.name, style = cond(18, spacing = 0.02f, color = if (chosen) Board.brandInk else Board.ink), maxLines = 1)
  }
}

@Composable
private fun RowScope.VisualChoice(visual: Visual, chosen: Boolean, motion: LiveMotion, play: PlayState, onClick: () -> Unit) {
  val shape = RoundedCornerShape(8.dp)
  Column(
    Modifier
      .weight(1f)
      .heightIn(min = 88.dp)
      .clip(shape)
      .background(Board.board)
      .then(if (chosen) Modifier.border(2.dp, Board.brand, shape) else Modifier)
      .selectable(chosen, role = Role.RadioButton, onClick = onClick)
      .semantics(mergeDescendants = true) { contentDescription = visual.label }
      .padding(8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    if (visual == Visual.Off) {
      Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(width = 26.dp, height = 2.dp).background(Board.dim)) }
    } else {
      LiveVisual(visual, motion, play, 44.dp, small = true)
    }
    Text(visual.short, style = cond(16, spacing = 0.02f, color = if (chosen) Board.brand else Board.ink), maxLines = 1, modifier = Modifier.padding(top = 6.dp))
  }
}
