package com.farolink.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.farolink.app.AudioMode
import com.farolink.app.CameraFacing
import com.farolink.app.LinkedPc
import com.farolink.app.RecordingAudio
import com.farolink.app.RecordingPhase
import com.farolink.protocol.AudioDevice
import com.farolink.protocol.SessionState
import com.farolink.protocol.UvcCompatibility
import com.farolink.protocol.VideoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ResponsiveScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test fun connectionOptionsRemainReachableInShortViewport() {
        var selected = false
        compose.setContent {
            FaroLinkTheme {
                Box(Modifier.width(600.dp).height(250.dp)) {
                    ConnectionModeScreen(UvcCompatibility.UnsupportedAndroid(11), { selected = true }, {}, {})
                }
            }
        }
        compose.onNodeWithText("Usar modo seguro").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(selected) }
        compose.onNodeWithText("Cancelar").performScrollTo().assertIsDisplayed()
    }

    @Test fun liveScreenKeepsStopVisibleAndAllowsCameraSwitch() {
        var switched = false
        var stopped = false
        compose.setContent {
            FaroLinkTheme(dark = true) {
                Box(Modifier.width(300.dp).height(240.dp)) {
                    LiveScreen(true, "Transmitiendo", CameraFacing.BACK, { switched = true }, { stopped = true }) {}
                }
            }
        }
        compose.onNodeWithText("Cambiar cámara").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(switched) }
        compose.onNodeWithText("Detener transmisión").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(stopped) }
    }

    @Test fun liveScreenFitsLandscapeWithLargeText() {
        compose.setContent {
            // Scaled so that 640 dp fit in any phone held upright; otherwise the portrait layout would be drawn.
            BoxWithConstraints(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalDensity provides Density(constraints.maxWidth / 640f, 2f)) {
                    FaroLinkTheme(dark = true) {
                        Box(Modifier.width(640.dp).height(300.dp)) { LiveScreen(true, "", CameraFacing.BACK, {}, {}) {} }
                    }
                }
            }
        }
        compose.onNodeWithText("Detener transmisión").assertIsDisplayed()
        compose.onNodeWithText("Cambiar cámara").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Calidad").performScrollTo().assertIsDisplayed()
    }

    @Test fun recordingButtonsFollowTheRecording() {
        val done = mutableListOf<String>()
        var recording by mutableStateOf(RecordingControls(supported = true, mode = AudioMode.PHONE, onStart = { done += "start" }, onStop = { done += "stop" }, onMute = { done += "mute $it" }))
        compose.setContent { FaroLinkTheme(dark = true) { LiveScreen(true, "", CameraFacing.BACK, {}, {}, recording = recording) {} } }
        compose.onNodeWithText("Grabar").performClick()
        compose.runOnIdle { recording = recording.copy(phase = RecordingPhase.RECORDING, millis = 12_000, audio = RecordingAudio.ACTIVE) }
        compose.onNodeWithText("● Grabando 00:12").assertIsDisplayed()
        compose.onNodeWithText("Silenciar").performClick()
        compose.runOnIdle { recording = recording.copy(audio = RecordingAudio.MUTED) }
        compose.onNodeWithText("Activar audio").performClick()
        compose.onNodeWithText("Detener grabación").performClick()
        compose.runOnIdle { recording = recording.copy(phase = RecordingPhase.STOPPING) }
        compose.onNodeWithText("Guardando…").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf("start", "mute true", "mute false", "stop"), done) }
    }

    @Test fun audioSheetOffersThePhoneAndThePc() {
        val device = AudioDevice("mic", "Micrófono de prueba")
        var chosen: Pair<AudioMode, AudioDevice?>? = null
        var refreshed = false
        compose.setContent {
            FaroLinkTheme(dark = true) {
                LiveScreen(true, "", CameraFacing.BACK, {}, {}, recording = RecordingControls(supported = true, devices = listOf(device),
                    onChooseAudio = { mode, source -> chosen = mode to source }, onRefreshDevices = { refreshed = true })) {}
            }
        }
        compose.onNodeWithText("Sin audio").performClick()
        compose.onNodeWithText("Micrófono del teléfono").assertIsDisplayed()
        compose.onNodeWithText("PC · Micrófono de prueba").performClick()
        compose.runOnIdle { assertTrue(refreshed); assertEquals(AudioMode.PC to device, chosen) }
    }

    @Test fun forgettingThePcAsksFirst() {
        var forgotten = 0
        compose.setContent { FaroLinkTheme { ForgetPcButton("PC 1") { forgotten++ } } }
        compose.onNodeWithText("Olvidar PC").performClick()
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertEquals(0, forgotten) }
        compose.onNodeWithText("Olvidar PC").performClick()
        compose.onNodeWithText("Olvidar").performClick()
        compose.runOnIdle { assertEquals(1, forgotten) }
    }

    @Test fun eachLinkedPcHasItsOwnActions() {
        val home = LinkedPc("a".repeat(64), "Casa")
        val lab = LinkedPc("b".repeat(64), "Oficina")
        val done = mutableListOf<String>()
        compose.setContent {
            FaroLinkTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LinkedPcList(listOf(home, lab), { done += "connect $it" }, { pin, name -> done += "rename $pin $name" }, { done += "forget $it" })
                }
            }
        }
        compose.onNodeWithText("Reconectar con Oficina").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Cambiar nombre de Casa").performScrollTo().performClick()
        compose.onNodeWithText("Guardar").performClick()
        compose.onNodeWithContentDescription("Olvidar Oficina").performScrollTo().performClick()
        compose.onNodeWithText("¿Olvidar Oficina?").assertIsDisplayed()
        compose.onNodeWithText("Olvidar").performClick()
        compose.runOnIdle { assertEquals(listOf("connect ${lab.pin}", "rename ${home.pin} Casa", "forget ${lab.pin}"), done) }
    }

    @Test fun startScreenBlocksNewAttemptsWhileConnecting() {
        val home = LinkedPc("a".repeat(64), "Casa")
        var cancelled = false
        compose.setContent {
            FaroLinkTheme {
                Box(Modifier.width(320.dp).height(480.dp)) {
                    StartScreen(SessionState.AWAITING_APPROVAL, "Esperando", home.pin, listOf(home), CameraFacing.BACK, StartActions({}, { _, _ -> }, {}, {}, { cancelled = true }, {})) {}
                }
            }
        }
        compose.onNodeWithText("Conectando con Casa").assertIsDisplayed()
        compose.onNodeWithText("Reconectar con PC vinculada").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Cancelar conexión").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(cancelled) }
    }

    @Test fun profilePickerOffersOnlyDetectedProfiles() {
        val candidate = VideoProfile(640, 480, 15)
        var selected: VideoProfile? = null
        compose.setContent { FaroLinkTheme { ProfilePicker(listOf(candidate), VideoProfile.DEFAULT, false, "", { selected = it }, {}) } }
        compose.onNodeWithText("1280 × 720 · 30 fps ▾").performClick()
        compose.onNodeWithText("640 × 480 · 15 fps").performClick()
        compose.runOnIdle { assertTrue(selected == candidate) }
    }
}
