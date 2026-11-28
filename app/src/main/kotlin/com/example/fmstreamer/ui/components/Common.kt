package com.example.fmstreamer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Side margin of every region on the screen. */
val Gutter = 20.dp

/** The calendar's hairline between regions. */
@Composable
fun Rule(modifier: Modifier = Modifier) {
  HorizontalDivider(modifier, thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * A region of the screen: a title row, its content, and a hairline under it. [badge] is a short
 * status on the right ([alert] colors it red). With [onToggle] the region folds: the title row
 * toggles it and [expanded] decides whether the content shows.
 */
@Composable
fun Section(
  title: String,
  modifier: Modifier = Modifier,
  badge: String? = null,
  alert: Boolean = false,
  expanded: Boolean = true,
  onToggle: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(modifier.fillMaxWidth()) {
    val toggle = if (onToggle != null) {
      Modifier
        .clickable(role = Role.Button, onClick = onToggle)
        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
    } else Modifier
    Row(
      toggle.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Gutter),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
      badge?.let {
        Text(
          it,
          style = MaterialTheme.typography.labelLarge,
          color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (onToggle != null) {
        Icon(
          if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(start = 8.dp),
        )
      }
    }
    AnimatedVisibility(expanded) {
      Column(
        Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) { content() }
    }
    Rule()
  }
}

/** Secondary explanatory text. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * One requirement: a check mark when met; otherwise a red warning, what's wrong ([detail]) and,
 * when there is one, the button that fixes it.
 */
@Composable
fun CheckRow(
  label: String,
  ok: Boolean,
  modifier: Modifier = Modifier,
  detail: String? = null,
  action: String? = null,
  onFix: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(
      if (ok) AppIcons.Check else AppIcons.Warning,
      contentDescription = if (ok) "OK" else "Needs attention",
      tint = if (ok) colors.onSurface else colors.error,
      modifier = Modifier.size(20.dp).align(if (!ok && detail != null) Alignment.Top else Alignment.CenterVertically).padding(top = if (!ok && detail != null) 2.dp else 0.dp),
    )
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
      Text(label, style = MaterialTheme.typography.bodyLarge)
      if (!ok && detail != null) Hint(detail)
    }
    if (!ok && action != null) {
      Button(
        onClick = onFix,
        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
      ) { Text(action) }
    }
  }
}

/** An icon-only button with a spoken label. */
@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  IconButton(onClick = onClick, modifier = modifier, enabled = enabled) { Icon(icon, contentDescription = label) }
}

/** A secondary pill button in ink. */
@Composable
fun InkOutlinedButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled) { Text(text) }
}
