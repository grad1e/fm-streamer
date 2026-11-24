package com.example.fmstreamer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A titled card. [badge] is a short status shown on the right, coloured by [good]. With
 * [onToggle] the card collapses: tapping the title calls it, and [expanded] decides what shows.
 */
@Composable
fun Section(
  title: String,
  modifier: Modifier = Modifier,
  badge: String? = null,
  good: Boolean = true,
  expanded: Boolean = true,
  onToggle: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        (if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        badge?.let {
          Text(
            it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
          )
        }
        if (onToggle != null) Text(if (expanded) "  ▲" else "  ▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (expanded) content()
    }
  }
}

/** Secondary explanatory text. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A requirement that is met (✅) or not (⚠️, with a button labelled [action] calling [onFix]). */
@Composable
fun Check(label: String, ok: Boolean, modifier: Modifier = Modifier, action: String? = "Fix", onFix: () -> Unit = {}) {
  Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text((if (ok) "✅ " else "⚠️ ") + label, Modifier.weight(1f))
    if (!ok && action != null) OutlinedButton(onClick = onFix) { Text(action) }
  }
}

/** A small rounded label in the surrounding content colour. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier) {
  val fg = LocalContentColor.current
  Surface(modifier, shape = RoundedCornerShape(50), color = fg.copy(alpha = 0.15f), contentColor = fg) {
    Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 13.sp)
  }
}

/** A compact text button for a single symbol (↑ ↓ ✎ ✕). */
@Composable
fun SymbolButton(symbol: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  TextButton(onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
    Text(symbol, fontSize = 18.sp)
  }
}
