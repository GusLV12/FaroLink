package com.farolink.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Same outlines as the Android ic_action drawables, so both applications use one visual language. */
internal object DesktopIcons {
    val Settings = icon("settings", "M10,3h4l0.5,2.3l2,0.8l2,-1.3l2.7,2.7l-1.3,2l0.8,2L23,12v2l-2.3,0.5l-0.8,2l1.3,2l-2.7,2.7l-2,-1.3l-2,0.8L14,23h-4l-0.5,-2.3l-2,-0.8l-2,1.3l-2.7,-2.7l1.3,-2l-0.8,-2L1,14v-2l2.3,-0.5l0.8,-2l-1.3,-2l2.7,-2.7l2,1.3l2,-0.8z M12,9a3,3 0,1 0,0 6a3,3 0,1 0,0 -6")
    val Usb = icon("usb", "M8,3h8v5H8z M6,8h12v7a6,6 0,0 1,-12 0z M12,19v3 M12,16V10 M12,10l-2,2 M12,10l2,2 M12,14l-3,-2 M12,15l3,-2")
    val Reconnect = icon("reconnect", "M6,3h7v4H6z M5,7h9v6a4.5,4.5 0,0 1,-9 0z M9.5,17.5V21 M16,9a5,5 0,0 1,4 2 M20,8v3h-3 M21,15a5,5 0,0 1,-5 4 M15,21v-3h3")
    val MicOff = icon("mic_off", "M9,9V6a3,3 0,0 1,6 0v4 M9,12v1a3,3 0,0 0,4.5 2.6 M6,12a6,6 0,0 0,10.2 4.3 M18,12c0,0.6 -0.1,1.2 -0.3,1.7 M12,18v3 M9,21h6 M4,4l16,16")
    val Lens = icon("lens", "M12,4a8,8 0,1 0,0 16a8,8 0,1 0,0 -16 M12,9.5a2.5,2.5 0,1 0,0 5a2.5,2.5 0,1 0,0 -5")
    val Stop = icon("stop", "M12,3a9,9 0,1 0,0 18a9,9 0,1 0,0 -18",
        fill = "M9,9h6v6H9z")
    // Drawn here because Windows shows the ✔ and ✖ characters as emoji, with colours of its own.
    val CheckOk = icon("check_ok", "M5,12.5l4.5,4.5L19,7.5")
    val CheckInfo = icon("check_info", "M12,3a9,9 0,1 0,0 18a9,9 0,1 0,0 -18 M12,11v5 M12,8v0.1")
    val CheckWarning = icon("check_warning", "M12,4l9,16H3z M12,10v4.5 M12,17v0.1")
    val CheckProblem = icon("check_problem", "M6,6l12,12 M18,6l-12,12")

    private fun icon(name: String, stroke: String, fill: String? = null): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(addPathNodes(stroke), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            if (fill != null) addPath(addPathNodes(fill), fill = SolidColor(Color.Black))
        }.build()
}
