package com.grad1e.fmlistener.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.grad1e.fmlistener.resources.Res
import com.grad1e.fmlistener.resources.barlow_condensed_medium
import com.grad1e.fmlistener.resources.barlow_condensed_semibold
import org.jetbrains.compose.resources.Font

/** A railway departure board, the same as the web page: matte black, white letters, amber lamps. */
object Board {
  val board = Color(0xFF111110)
  val strip = Color(0xFF0C0C0B)
  val tile = Color(0xFF232321)
  val tileTop = Color(0xFF2B2B28)
  val split = Color(0xFF080808)
  val rule = Color(0xFF2A2A27)
  val ink = Color(0xFFF5F5F0)
  val muted = Color(0xFFA3A29A)
  val dim = Color(0xFF8C8B83)
  val brand = Color(0xFFF5A300)
  val brandInk = Color(0xFF141005)
  val brandSoft = Color(0xFF2B2210)
  val bad = Color(0xFFFF6B5E)
  val badSoft = Color(0xFF4A1A15)
}

/** Barlow Condensed, the board's lettering. */
val LocalCondensed = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@Composable
fun BoardTheme(content: @Composable () -> Unit) {
  val condensed = FontFamily(
    Font(Res.font.barlow_condensed_medium, FontWeight.Medium),
    Font(Res.font.barlow_condensed_semibold, FontWeight.SemiBold),
  )
  val scheme = darkColorScheme(
    primary = Board.brand,
    onPrimary = Board.brandInk,
    background = Board.board,
    onBackground = Board.ink,
    surface = Board.board,
    onSurface = Board.ink,
    surfaceVariant = Board.tile,
    onSurfaceVariant = Board.muted,
    surfaceContainer = Board.tile,
    outline = Board.dim,
    error = Board.bad,
  )
  androidx.compose.runtime.CompositionLocalProvider(LocalCondensed provides condensed) {
    MaterialTheme(colorScheme = scheme, content = content)
  }
}

@Composable
fun cond(size: Int, weight: FontWeight = FontWeight.SemiBold, spacing: Float = 0.06f, color: Color = Board.ink) =
  TextStyle(fontFamily = LocalCondensed.current, fontWeight = weight, fontSize = size.sp, letterSpacing = spacing.em, color = color)

fun body(size: Int = 17, color: Color = Board.muted) = TextStyle(fontSize = size.sp, color = color, lineHeight = (size * 1.4f).sp)
