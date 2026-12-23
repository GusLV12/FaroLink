package com.farolink.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.farolink.app.AudioMode
import com.farolink.app.CameraFacing
import com.farolink.app.R
import com.farolink.app.RECORDING_MESSAGE
import com.farolink.app.RecordingAudio
import com.farolink.app.RecordingPhase
import com.farolink.app.formatDuration
import com.farolink.app.recordingAudioLabel
import com.farolink.protocol.AudioDevice
import com.farolink.protocol.VideoProfile

internal data class RecordingControls(
    val phase: RecordingPhase = RecordingPhase.IDLE, val millis: Long = 0, val message: String = "", val supported: Boolean = false,
    val onStart: () -> Unit = {}, val onStop: () -> Unit = {},
    val mode: AudioMode = AudioMode.NONE, val devices: List<AudioDevice> = emptyList(), val pcDevice: AudioDevice? = null,
    val audio: RecordingAudio = RecordingAudio.OFF,
    val onChooseAudio: (AudioMode, AudioDevice?) -> Unit = { _, _ -> }, val onRefreshDevices: () -> Unit = {},
    val onMute: (Boolean) -> Unit = {},
)

internal data class QualityControls(
    val profiles: List<VideoProfile> = emptyList(), val selected: VideoProfile = VideoProfile.DEFAULT,
    val pending: Boolean = false, val status: String = "",
    val onSelect: (VideoProfile) -> Unit = {}, val onRefresh: () -> Unit = {},
    val zoomRatio: Float = 1f, val zoomMin: Float = 1f, val zoomMax: Float = 1f, val onZoom: (Float) -> Unit = {},
    val capturedFps: Double = 0.0, val encodedFps: Double = 0.0, val sentFps: Double = 0.0,
)

/** Quick zoom steps that the camera really offers; none when it cannot zoom. */
internal fun zoomStops(min: Float, max: Float): List<Float> {
    if (max <= min) return emptyList()
    val stops = (listOf(min) + listOf(1f, 2f, 4f).filter { it > min && it <= max })
    return if (stops.size == 1) stops + max else stops
}

private fun Float.asZoom() = "%.1f".format(java.util.Locale.ROOT, this).removeSuffix(".0") + "×"
private fun Double.asFps() = "%.1f".format(java.util.Locale.ROOT, this)

/** The one message worth covering the image for; the state that the buttons already show is left out. */
internal fun liveNote(transmitting: Boolean, message: String, recording: RecordingControls, quality: QualityControls): String = when {
    quality.pending -> quality.status
    // The recorder can lose the microphone without a message of its own.
    recording.phase == RecordingPhase.RECORDING && recording.audio == RecordingAudio.UNAVAILABLE && recording.message == RECORDING_MESSAGE -> recordingAudioLabel(recording.audio)
    recording.message.isNotEmpty() && recording.message != RECORDING_MESSAGE -> recording.message
    !transmitting -> message
    !recording.supported && recording.phase == RecordingPhase.IDLE -> "La grabación no está disponible en este modo."
    else -> ""
}

private enum class LiveSheet { AUDIO, DETAILS }

/** The camera screen: the image takes all the room that the bar leaves, and stopping never needs scrolling. */
@Composable
internal fun LiveScreen(
    transmitting: Boolean, message: String, facing: CameraFacing, onChangeCamera: () -> Unit, onStop: () -> Unit,
    modifier: Modifier = Modifier, recording: RecordingControls = RecordingControls(), quality: QualityControls = QualityControls(),
    video: @Composable (Modifier) -> Unit,
) {
    var sheet by remember { mutableStateOf<LiveSheet?>(null) }
    val note = liveNote(transmitting, message, recording, quality)
    var noteHidden by remember(note) { mutableStateOf(false) }
    // The same refusal can happen twice, so every new attempt shows its message again.
    val shown = recording.copy(onStart = { noteHidden = false; recording.onStart() })
    val change = { noteHidden = false; onChangeCamera() }
    val openAudio = { recording.onRefreshDevices(); sheet = LiveSheet.AUDIO }
    val openDetails = { sheet = LiveSheet.DETAILS }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val image: @Composable (Modifier) -> Unit = { place ->
            Box(place) {
                video(Modifier.fillMaxSize())
                LiveStatus(transmitting, recording, if (noteHidden) "" else note, { noteHidden = true }, Modifier.align(Alignment.TopStart).padding(12.dp))
                ZoomSteps(quality, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }
        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
            // Wider with large text, so that no word is split.
            val sideWidth = 168.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
            Row(Modifier.fillMaxSize()) {
                image(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(sideWidth).fillMaxHeight().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        RecordButton(shown)
                        Row(Modifier.fillMaxWidth()) {
                            AudioButton(shown, openAudio, Modifier.weight(1f))
                            CameraButton(facing, !quality.pending, change, Modifier.weight(1f))
                        }
                        DetailsButton(openDetails, Modifier.fillMaxWidth())
                    }
                    StopButton(onStop, Modifier.fillMaxWidth())
                }
            }
        } else {
            val barHeight = maxHeight * 0.65f
            Column(Modifier.fillMaxSize()) {
                image(Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.fillMaxWidth().heightIn(max = barHeight).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalAlignment = Alignment.Bottom) {
                        AudioButton(shown, openAudio, Modifier.weight(1f))
                        RecordButton(shown, Modifier.weight(1.3f))
                        CameraButton(facing, !quality.pending, change, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        DetailsButton(openDetails)
                        StopButton(onStop, Modifier.weight(1f))
                    }
                }
            }
        }
    }
    when (sheet) {
        LiveSheet.AUDIO -> AudioSheet(recording) { sheet = null }
        LiveSheet.DETAILS -> DetailsSheet(message, quality.copy(onSelect = { noteHidden = false; sheet = null; quality.onSelect(it) })) { sheet = null }
        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveStatus(transmitting: Boolean, recording: RecordingControls, note: String, onHideNote: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (transmitting) StatusPill("● Cámara activa", colors.tertiaryContainer, colors.onTertiaryContainer)
            else StatusPill("Iniciando cámara", colors.surfaceContainerHigh, colors.onSurface)
            if (recording.phase == RecordingPhase.RECORDING) {
                val muted = if (recording.audio == RecordingAudio.MUTED) " · silenciado" else ""
                StatusPill("● Grabando ${formatDuration(recording.millis)}$muted", colors.errorContainer, colors.onErrorContainer)
            }
        }
        if (note.isNotEmpty()) Surface(color = colors.surface.copy(alpha = 0.88f), contentColor = colors.onSurface, shape = MaterialTheme.shapes.medium) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(note, Modifier.weight(1f, fill = false).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onHideNote) { Text("Ocultar") }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, container: Color, content: Color) = Surface(color = container, contentColor = content, shape = CircleShape) {
    Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun ZoomSteps(quality: QualityControls, modifier: Modifier) {
    val stops = zoomStops(quality.zoomMin, quality.zoomMax)
    if (stops.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Row(modifier.clip(CircleShape).background(colors.surface.copy(alpha = 0.7f)).selectableGroup()) {
        stops.forEach { stop ->
            val selected = kotlin.math.abs(quality.zoomRatio - stop) < 0.05f
            Box(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape).background(if (selected) colors.onSurface else Color.Transparent)
                    .selectable(selected, enabled = !quality.pending, role = Role.RadioButton) { quality.onZoom(stop) }
                    .semantics { contentDescription = "Zoom ${stop.asZoom()}" }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stop.asZoom(), color = if (selected) colors.surface else colors.onSurface, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

private val PressEasing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/** Round control with its name below. Android turns the motion off together with the system animations. */
@Composable
private fun BarButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, state: String? = null, circle: @Composable () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(140, easing = PressEasing), label = "press")
    Column(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(MaterialTheme.shapes.large)
            .clickable(touches, androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (state != null) stateDescription = state }
            .padding(vertical = 4.dp).alpha(if (enabled) 1f else 0.45f),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        circle()
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RoundIcon(@DrawableRes icon: Int) = Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
}

@Composable
private fun RecordButton(recording: RecordingControls, modifier: Modifier = Modifier) {
    val idle = recording.phase == RecordingPhase.IDLE
    val label = when (recording.phase) {
        RecordingPhase.IDLE -> "Grabar"
        RecordingPhase.STARTING, RecordingPhase.RECORDING -> "Detener grabación"
        RecordingPhase.STOPPING -> "Guardando…"
    }
    val side by animateDpAsState(if (idle) 48.dp else 26.dp, tween(200, easing = PressEasing), label = "record size")
    val corner by animateDpAsState(if (idle) 24.dp else 6.dp, tween(200, easing = PressEasing), label = "record corner")
    BarButton(label, if (idle) recording.onStart else recording.onStop, modifier, enabled = if (idle) recording.supported else recording.phase != RecordingPhase.STOPPING) {
        Box(Modifier.size(64.dp).border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(side).background(RecordRed, RoundedCornerShape(corner)))
        }
    }
}

/** Chooses the source before recording; once recording, the source is fixed and the same button mutes it. */
@Composable
private fun AudioButton(recording: RecordingControls, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (recording.phase == RecordingPhase.IDLE) {
        val label = when (recording.mode) { AudioMode.NONE -> "Sin audio"; AudioMode.PHONE -> "Audio: teléfono"; AudioMode.PC -> "Audio: PC" }
        BarButton(label, onOpen, modifier) { RoundIcon(if (recording.mode == AudioMode.NONE) R.drawable.ic_action_mic_off else R.drawable.ic_action_mic) }
        return
    }
    val muted = recording.audio == RecordingAudio.MUTED
    val canMute = muted || recording.audio == RecordingAudio.ACTIVE
    val label = when { muted -> "Activar audio"; canMute -> "Silenciar"; else -> "Sin audio" }
    BarButton(label, { recording.onMute(!muted) }, modifier, enabled = canMute && recording.phase == RecordingPhase.RECORDING) { RoundIcon(if (canMute && muted) R.drawable.ic_action_mic else R.drawable.ic_action_mic_off) }
}

@Composable
private fun CameraButton(facing: CameraFacing, enabled: Boolean, onChange: () -> Unit, modifier: Modifier = Modifier) =
    BarButton("Cambiar cámara", onChange, modifier, enabled, if (facing == CameraFacing.BACK) "Cámara trasera" else "Cámara frontal") { RoundIcon(R.drawable.ic_action_switch_camera) }

@Composable
private fun DetailsButton(onClick: () -> Unit, modifier: Modifier = Modifier) = OutlinedButton(onClick, modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp)) { Text("Calidad") }

@Composable
private fun StopButton(onStop: () -> Unit, modifier: Modifier) = Button(
    onStop, modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp), contentPadding = ButtonDefaults.TextButtonContentPadding,
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
) { Text("Detener transmisión", textAlign = TextAlign.Center) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveSheetFrame(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            content()
        }
    }

@Composable
internal fun AudioSheet(recording: RecordingControls, onClose: () -> Unit) = LiveSheetFrame("Audio de la grabación", onClose) {
    val choose = { mode: AudioMode, device: AudioDevice? -> onClose(); recording.onChooseAudio(mode, device) }
    Text("Solo afecta al vídeo que guardas en el teléfono.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.selectableGroup()) {
        AudioOption("Sin audio", "Graba solo la imagen", recording.mode == AudioMode.NONE) { choose(AudioMode.NONE, null) }
        AudioOption("Micrófono del teléfono", "Pide permiso la primera vez", recording.mode == AudioMode.PHONE) { choose(AudioMode.PHONE, null) }
        recording.devices.forEach { device ->
            AudioOption("PC · ${device.name}", "La PC avisa mientras se usa", recording.mode == AudioMode.PC && recording.pcDevice == device) { choose(AudioMode.PC, device) }
        }
        if (recording.devices.isEmpty()) AudioOption("Audio de la PC", "La PC no ofrece ningún dispositivo de audio", selected = false, enabled = false) {}
    }
}

@Composable
private fun AudioOption(title: String, detail: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).alpha(if (enabled) 1f else 0.5f),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null, enabled = enabled)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DetailsSheet(message: String, quality: QualityControls, onClose: () -> Unit) = LiveSheetFrame("Calidad y detalles", onClose) {
    ProfilePicker(quality.profiles, quality.selected, quality.pending, quality.status, quality.onSelect, quality.onRefresh)
    if (quality.zoomMax > quality.zoomMin) {
        Text("Zoom: ${quality.zoomRatio.asZoom()}", style = MaterialTheme.typography.bodyLarge)
        Slider(quality.zoomRatio.coerceIn(quality.zoomMin, quality.zoomMax), quality.onZoom, Modifier.semantics { stateDescription = quality.zoomRatio.asZoom() }, enabled = !quality.pending, valueRange = quality.zoomMin..quality.zoomMax)
    } else Text("Zoom no disponible en este modo.", style = MaterialTheme.typography.bodyMedium)
    Text(message, style = MaterialTheme.typography.bodyMedium)
    Text("Captura: ${quality.capturedFps.asFps()} fps · Codificados: ${quality.encodedFps.asFps()} fps · Enviados: ${quality.sentFps.asFps()} fps", style = MaterialTheme.typography.bodySmall)
    Text("FaroLink ${com.farolink.protocol.BuildInfo.VERSION} · ${com.farolink.protocol.BuildInfo.ID}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
