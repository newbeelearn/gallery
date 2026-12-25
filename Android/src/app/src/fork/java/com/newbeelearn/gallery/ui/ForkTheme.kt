package com.newbeelearn.gallery.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.proto.Theme
import com.google.ai.edge.gallery.ui.theme.ThemeSettings

private val Light =
  lightColorScheme(
    primary = Color(0xFF0B6B57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE1),
    onPrimaryContainer = Color(0xFF04382D),
    secondary = Color(0xFF4A635B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE8E3),
    onSecondaryContainer = Color(0xFF1B302A),
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3B3),
    onTertiaryContainer = Color(0xFF3F2800),
    background = Color(0xFFF7FAF9),
    onBackground = Color(0xFF14201C),
    surface = Color(0xFFF7FAF9),
    onSurface = Color(0xFF14201C),
    surfaceVariant = Color(0xFFE1E9E6),
    onSurfaceVariant = Color(0xFF465650),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5F3),
    surfaceContainer = Color(0xFFEAF0ED),
    surfaceContainerHigh = Color(0xFFE4EBE8),
    surfaceContainerHighest = Color(0xFFDDE6E2),
    outline = Color(0xFF74847E),
    outlineVariant = Color(0xFFC6D2CD),
  )

private val Dark =
  darkColorScheme(
    primary = Color(0xFF8FE3CB),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF0B4D3F),
    onPrimaryContainer = Color(0xFFC3F3E4),
    secondary = Color(0xFFB2CCC3),
    onSecondary = Color(0xFF1D352E),
    secondaryContainer = Color(0xFF2C443D),
    onSecondaryContainer = Color(0xFFD5E8E1),
    tertiary = Color(0xFFF5BF62),
    onTertiary = Color(0xFF432C00),
    tertiaryContainer = Color(0xFF5E4100),
    onTertiaryContainer = Color(0xFFFFDEA6),
    background = Color(0xFF0F1513),
    onBackground = Color(0xFFDDE5E1),
    surface = Color(0xFF0F1513),
    onSurface = Color(0xFFDDE5E1),
    surfaceVariant = Color(0xFF3A4742),
    onSurfaceVariant = Color(0xFFB6C5BF),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF151C1A),
    surfaceContainer = Color(0xFF1A2220),
    surfaceContainerHigh = Color(0xFF242D2A),
    surfaceContainerHighest = Color(0xFF2F3835),
    outline = Color(0xFF82928C),
    outlineVariant = Color(0xFF3A4742),
  )

private val ForkShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
  )

@Composable
fun ForkTheme(content: @Composable () -> Unit) {
  val choice = ThemeSettings.themeOverride.value
  val dark =
    when (choice) {
      Theme.THEME_DARK -> true
      Theme.THEME_LIGHT -> false
      else -> isSystemInDarkTheme()
    }
  MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    shapes = ForkShapes,
    typography = MaterialTheme.typography,
    content = content,
  )
}
