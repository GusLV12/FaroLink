package com.farolink.desktop

import androidx.compose.material3.Typography
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Text size relative to the normal one; layouts use it to stack sooner when the text is large. */
internal val LocalTextScale = staticCompositionLocalOf { 1f }

/** Windows offers 100 to 225 percent; anything else is treated as a damaged value. */
internal fun textScale(percent: Int?): Float = if (percent == null || percent !in 100..225) 1f else percent / 100f

/** Settings > Accessibility > Text size. Compose does not apply it by itself. Read when the window opens. */
internal fun windowsTextScale(): Float = textScale(runCatching {
    val key = "Software\\Microsoft\\Accessibility"
    if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, key, "TextScaleFactor"))
        Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, key, "TextScaleFactor") else null
}.getOrNull())

/** Scales the theme instead of the density because dialogs create their own density. */
internal fun Typography.scaled(scale: Float): Typography {
    if (scale == 1f) return this
    fun TextStyle.s() = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
    return Typography(displayLarge.s(), displayMedium.s(), displaySmall.s(), headlineLarge.s(), headlineMedium.s(), headlineSmall.s(),
        titleLarge.s(), titleMedium.s(), titleSmall.s(), bodyLarge.s(), bodyMedium.s(), bodySmall.s(), labelLarge.s(), labelMedium.s(), labelSmall.s())
}
