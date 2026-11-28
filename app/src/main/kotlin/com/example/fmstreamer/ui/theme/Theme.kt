package com.example.fmstreamer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

private val LocalCalendarColors = staticCompositionLocalOf { CalendarDay }

/** The calendar palette for parts Material's color roles don't name (saffron, day fills). */
object Calendar {
  val colors: CalendarColors
    @Composable @ReadOnlyComposable get() = LocalCalendarColors.current
}

private fun CalendarColors.scheme(dark: Boolean): ColorScheme {
  val base = if (dark) darkColorScheme() else lightColorScheme()
  return base.copy(
    primary = ink, onPrimary = paper,
    primaryContainer = saffron, onPrimaryContainer = onSaffron,
    secondary = inkSoft, onSecondary = paper,
    secondaryContainer = dayMid, onSecondaryContainer = ink,
    tertiary = saffron, onTertiary = onSaffron,
    background = paper, onBackground = ink,
    surface = paper, onSurface = ink,
    surfaceVariant = paperDeep, onSurfaceVariant = inkSoft,
    surfaceContainerLowest = paper, surfaceContainerLow = paper, surfaceContainer = paperDeep,
    surfaceContainerHigh = paperDeep, surfaceContainerHighest = paperDeep,
    outline = inkSoft, outlineVariant = rule,
    error = red, onError = onRed,
    inverseSurface = ink, inverseOnSurface = paper,
  )
}

/** Fixed palette on purpose (no wallpaper colors): the calendar is the app's identity. */
@Composable
fun FMStreamerTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  val colors = if (darkTheme) CalendarNight else CalendarDay
  CompositionLocalProvider(LocalCalendarColors provides colors) {
    MaterialTheme(colorScheme = colors.scheme(darkTheme), typography = Typography, content = content)
  }
}
