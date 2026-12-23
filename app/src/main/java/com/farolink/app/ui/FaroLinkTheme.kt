package com.farolink.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Every role in use is set: the ones left out fall back to the lilac tones of Material. Amber means that the camera is on. */
private val FaroLight = lightColorScheme(
    primary = Color(0xFF126B4D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7F3E3),
    onPrimaryContainer = Color(0xFF002115),
    secondary = Color(0xFF4D6357),
    secondaryContainer = Color(0xFFD0E8D8),
    onSecondaryContainer = Color(0xFF15211B),
    tertiaryContainer = Color(0xFFFFE3A3),
    onTertiaryContainer = Color(0xFF3D2B00),
    background = Color(0xFFF8FBF8),
    onBackground = Color(0xFF15211B),
    surface = Color(0xFFF8FBF8),
    onSurface = Color(0xFF15211B),
    surfaceVariant = Color(0xFFE8F0EA),
    onSurfaceVariant = Color(0xFF4D6357),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5F1),
    surfaceContainer = Color(0xFFEBF2ED),
    surfaceContainerHigh = Color(0xFFE8F0EA),
    surfaceContainerHighest = Color(0xFFE2EBE5),
    outline = Color(0xFF6B7F74),
    outlineVariant = Color(0xFFC8D6CC),
    error = Color(0xFFB3261E),
)

/** Used while the camera image fills the screen, so that nothing around it glares. */
private val FaroDark = darkColorScheme(
    primary = Color(0xFF70D5AD),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005137),
    secondary = Color(0xFFB0CCBC),
    secondaryContainer = Color(0xFF354B3E),
    tertiaryContainer = Color(0xFFFFD166),
    onTertiaryContainer = Color(0xFF3D2B00),
    background = Color(0xFF101715),
    onBackground = Color(0xFFE3EBE6),
    surface = Color(0xFF101715),
    onSurface = Color(0xFFE3EBE6),
    surfaceVariant = Color(0xFF1B2721),
    onSurfaceVariant = Color(0xFFB0CCBC),
    surfaceContainerLowest = Color(0xFF0B100E),
    surfaceContainerLow = Color(0xFF1B2721),
    surfaceContainer = Color(0xFF1F2C26),
    surfaceContainerHigh = Color(0xFF26352E),
    surfaceContainerHighest = Color(0xFF2E3F37),
    outline = Color(0xFF8AA396),
    outlineVariant = Color(0xFF3A4D43),
    errorContainer = Color(0xFFB3261E),
    onErrorContainer = Color(0xFFFFFFFF),
    error = Color(0xFFFFB4AB),
)

internal val RecordRed = Color(0xFFE5483D)

@Composable
fun FaroLinkTheme(dark: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) FaroDark else FaroLight, content = content)
}
