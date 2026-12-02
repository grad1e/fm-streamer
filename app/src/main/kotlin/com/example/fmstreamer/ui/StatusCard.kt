package com.example.fmstreamer.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fmstreamer.radio.PhoneBattery
import com.example.fmstreamer.service.DataUse
import com.example.fmstreamer.service.StreamController
import com.example.fmstreamer.ui.components.Hint
import com.example.fmstreamer.ui.components.Section
import com.example.fmstreamer.service.StreamState
import com.example.fmstreamer.ui.components.AppIcons
import com.example.fmstreamer.ui.components.Gutter
import com.example.fmstreamer.ui.components.Rule
import com.example.fmstreamer.ui.theme.Calendar
import com.example.fmstreamer.ui.theme.Numerals

fun listenersText(n: Int) = when (n) {
  0 -> "nobody listening"
  1 -> "1 listening"
  else -> "$n listening"
}

/** The leaf's headline state. */
private enum class Air(val label: String) {
  STOPPED("Stopped"), NO_ENGINE("No radio"), NO_ANTENNA("No antenna"), ON_AIR("On air"), RADIO_OFF("Radio off")
}

private fun StreamState.air() = when {
  !running -> Air.STOPPED
  !engineConnected -> Air.NO_ENGINE
  !antenna -> Air.NO_ANTENNA
  radio.on -> Air.ON_AIR
  else -> Air.RADIO_OFF
}

/**
 * Today's calendar leaf: what's on air in one look. The frequency is the huge numeral, then the
 * station and song, then listeners, today's listening and the phone's battery, then Start/Stop.
 */
@Composable
fun StatusLeaf(
  state: StreamState,
  /** A failed check is shown above: the leaf mutes its ink and leaves the fix to that block. */
  problemShown: Boolean,
  listenedTodayMs: Long,
  battery: PhoneBattery.Reading?,
  onStart: () -> Unit,
  onStop: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val air = state.air()
  val colors = MaterialTheme.colorScheme
  Column(modifier.fillMaxWidth()) {
  Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 20.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      AirChip(air)
      Spacer(Modifier.weight(1f))
      val sound = when {
        air != Air.ON_AIR -> null
        state.live -> "Sound coming through"
        else -> "No sound yet"
      }
      sound?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant) }
    }

    val numeral = if (air == Air.STOPPED) "Off" else state.radio.frequency ?: "—"
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
      FrequencyNumeral(numeral, faded = air != Air.ON_AIR || problemShown, modifier = Modifier.weight(1f, fill = false))
      if (air != Air.STOPPED && state.radio.frequency != null) {
        Text(
          "MHz",
          style = TextStyle(fontFamily = Numerals, fontWeight = FontWeight.Medium, fontSize = 28.sp),
          color = colors.onSurfaceVariant,
          modifier = Modifier.padding(start = 6.dp, bottom = 14.dp),
        )
      }
    }

    when {
      problemShown && (air == Air.NO_ENGINE || air == Air.NO_ANTENNA) ->
        Text("Waiting for the fix above.", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
      air == Air.ON_AIR -> {
        val name = state.stationName
        if (name != null) Text(name, style = MaterialTheme.typography.headlineSmall)
        else Text("This station doesn't send its name", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        state.song?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
      }
      air == Air.STOPPED -> Text("The radio and the web page are off.", style = MaterialTheme.typography.bodyLarge)
      air == Air.NO_ENGINE -> Text("Shizuku isn't connected, so there's no radio.", style = MaterialTheme.typography.bodyLarge)
      air == Air.NO_ANTENNA -> Text("Plug the wired earphones back in: they're the FM antenna.", style = MaterialTheme.typography.bodyLarge)
      else -> Text("Turns on when someone presses Play on the web page.", style = MaterialTheme.typography.bodyLarge)
    }

    Facts(state, listenedTodayMs, battery, Modifier.padding(top = 18.dp))

    if (state.running && state.mobileData) {
      Text(
        "On mobile data: streaming at ${StreamController.MOBILE_BITRATE / 1000} kbps to keep the sound steady.",
        style = MaterialTheme.typography.labelLarge,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp),
      )
    }

    if (state.running) {
      OutlinedButton(
        onClick = onStop,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Transparent, contentColor = colors.onSurface),
        border = BorderStroke(1.5.dp, colors.onSurface),
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 48.dp),
      ) {
        Text("Stop streaming")
      }
    } else {
      Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 48.dp)) {
        Text("Start streaming")
      }
    }
  }
  Rule()
  }
}

@Composable
private fun AirChip(air: Air) {
  val cal = Calendar.colors
  val (fill, ink, edge) = when (air) {
    Air.ON_AIR -> Triple(cal.saffron, cal.onSaffron, cal.saffron)
    Air.NO_ENGINE, Air.NO_ANTENNA -> Triple(cal.red, cal.onRed, cal.red)
    Air.STOPPED, Air.RADIO_OFF -> Triple(Color.Transparent, cal.ink, cal.ink)
  }
  Row(
    Modifier
      .background(fill, RoundedCornerShape(4.dp))
      .border(1.dp, edge, RoundedCornerShape(4.dp))
      .padding(horizontal = 10.dp, vertical = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (air == Air.ON_AIR) {
      Box(Modifier.size(8.dp).background(ink, CircleShape))
      Spacer(Modifier.width(8.dp))
    }
    Text(air.label.uppercase(), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp), color = ink)
  }
}

/**
 * The frequency set like a calendar date. Changing station turns it like a leaf (slides up),
 * or cuts straight across when the system's animations are off.
 */
@Composable
private fun FrequencyNumeral(text: String, faded: Boolean, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val animate = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
  val color = if (faded) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
  AnimatedContent(
    targetState = text,
    transitionSpec = {
      if (animate) {
        (slideInVertically(tween(320)) { it / 3 } + fadeIn(tween(320))) togetherWith
          (slideOutVertically(tween(220)) { -it / 3 } + fadeOut(tween(160)))
      } else {
        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
      }
    },
    label = "frequency",
    modifier = modifier,
  ) { value ->
    BasicText(
      value,
      style = TextStyle(fontFamily = Numerals, fontWeight = FontWeight.SemiBold, fontSize = 128.sp, lineHeight = 120.sp, letterSpacing = (-2).sp, color = color),
      maxLines = 1,
      autoSize = TextAutoSize.StepBased(minFontSize = 56.sp, maxFontSize = 128.sp),
      modifier = Modifier.semantics { contentDescription = if (value == "Off" || value == "—") value else "$value megahertz" },
    )
  }
}

/** Three facts under the hairline: listening now, listened today, battery. */
@Composable
private fun Facts(state: StreamState, listenedTodayMs: Long, battery: PhoneBattery.Reading?, modifier: Modifier = Modifier) {
  Column(modifier) {
    Rule()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Fact(if (state.running) "${state.listeners}" else "–", "listening now", Modifier.weight(1f))
      Fact(durationShort(listenedTodayMs), "listened today", Modifier.weight(1f))
      val low = battery != null && battery.percent <= 20 && !battery.charging
      Fact(
        battery?.let { "${it.percent}%" } ?: "–",
        when {
          battery == null -> "battery"
          battery.charging -> "charging"
          low -> "battery low"
          else -> "battery"
        },
        Modifier.weight(1f),
        alert = low,
        charging = battery?.charging == true,
      )
    }
  }
}

@Composable
internal fun Fact(value: String, label: String, modifier: Modifier = Modifier, alert: Boolean = false, charging: Boolean = false) {
  val colors = MaterialTheme.colorScheme
  Column(modifier.semantics(mergeDescendants = true) {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      // One line always: at large font sizes "1 h 52 m" shrinks to fit its third of the row
      // instead of wrapping its "m" onto a second line.
      BasicText(
        value,
        style = TextStyle(
          fontFamily = Numerals, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 34.sp,
          color = if (alert) colors.error else colors.onSurface,
        ),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 30.sp),
        modifier = Modifier.weight(1f, fill = false),
      )
      if (charging) Icon(AppIcons.Bolt, contentDescription = null, modifier = Modifier.size(20.dp).padding(start = 2.dp))
    }
    Text(label, style = MaterialTheme.typography.labelMedium, color = if (alert) colors.error else colors.onSurfaceVariant, maxLines = 2)
  }
}

/** "0 m", "35 m", "1 h 52 m". */
fun durationShort(ms: Long): String {
  val minutes = (ms / 60_000).toInt()
  return when {
    minutes < 60 -> "$minutes m"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} m"
  }
}


/**
 * The phone's network use, in the leaf's three-fact style: what it sends now, and today's
 * totals per network (the phone is only the radio, so this is the stream plus Tailscale). On mobile data a hint gives the cost of one listener per hour.
 */
@Composable
fun DataUseSection(use: DataUse, modifier: Modifier = Modifier) {
  val sending = use.sendingKbps
  Section(
    "Data use",
    modifier,
    badge = when {
      sending == null -> "not streaming"
      use.onMobile -> "on mobile data"
      else -> "on Wi-Fi"
    },
  ) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Fact(sending?.let { "$it kbps" } ?: "–", "sending now", Modifier.weight(1f))
      Fact(bytesShort(use.mobileTodayBytes), "mobile data today", Modifier.weight(1f))
      Fact(bytesShort(use.wifiTodayBytes), "Wi-Fi today", Modifier.weight(1f))
    }
    if (sending != null && use.onMobile) {
      Hint("Each listener uses about ${(StreamController.MOBILE_BITRATE / 8L * 3600 + 500_000) / 1_000_000} MB an hour on mobile data.")
    }
  }
}

/** "820 KB", "41.9 MB", "1.2 GB" (powers of 1000, as Android's data usage screen counts). */
fun bytesShort(bytes: Long): String = when {
  bytes < 1_000_000 -> "${bytes / 1_000} KB"
  bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
  else -> "%.1f GB".format(bytes / 1e9)
}
