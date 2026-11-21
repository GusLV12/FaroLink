package com.farolink.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val FaroLight = lightColorScheme(
    primary = Color(0xFF126B4D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7F3E3),
    onPrimaryContainer = Color(0xFF002115),
    secondary = Color(0xFF4D6357),
    secondaryContainer = Color(0xFFD0E8D8),
    surface = Color(0xFFF8FBF8),
    surfaceVariant = Color(0xFFE8F0EA),
    error = Color(0xFFB3261E),
)

private val FaroDark = darkColorScheme(
    primary = Color(0xFF70D5AD),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005137),
    secondary = Color(0xFFB0CCBC),
    secondaryContainer = Color(0xFF354B3E),
    surface = Color(0xFF101715),
    surfaceVariant = Color(0xFF1B2721),
    error = Color(0xFFFFB4AB),
)

@Composable
fun FaroLinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FaroLight, content = content)
}
