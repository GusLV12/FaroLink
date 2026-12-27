package com.farolink.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.graphics.vector.ImageVector
import com.farolink.desktop.usb.AssistantState
import com.farolink.desktop.usb.assistantDeviceGroups
import com.farolink.desktop.usb.CheckStatus
import com.farolink.desktop.usb.CompatibilityProfiles
import com.farolink.desktop.usb.ConnectionAssistant
import com.farolink.desktop.usb.NativeAccessoryInspector
import com.farolink.desktop.usb.LocalAdbMonitor
import com.farolink.desktop.usb.NativeUsbHost
import com.farolink.desktop.usb.NativeUsbScanner
import com.farolink.desktop.usb.WindowsUvcCameras
import com.farolink.desktop.usb.WindowsWebcamSource
import com.farolink.desktop.usb.NativeLibraries
import com.farolink.desktop.usb.WindowsVirtualCameraOutput
import java.nio.ByteBuffer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.farolink.protocol.ConnectionMode
import com.farolink.protocol.BuildInfo

fun main() = application {
    var instance by remember { mutableStateOf(SingleInstance.acquire()) }
    if (instance == null) AlreadyOpenWindow(onRetry = { instance = SingleInstance.acquire() }, onClose = ::exitApplication)
    else DesktopWindow(onClose = ::exitApplication)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlreadyOpenWindow(onRetry: () -> Unit, onClose: () -> Unit) {
    Window(onCloseRequest = onClose, title = "FaroLink Desktop", icon = remember { AppIcon.render(256).toPainter() }, state = rememberWindowState(width = 520.dp, height = 320.dp)) {
        FaroDesktopTheme(remember { windowsTextScale() }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("FaroLink Desktop ya está abierto", style = MaterialTheme.typography.titleLarge)
                Text("Usa la ventana que ya tienes abierta; puedes encontrarla en la barra de tareas. Solo una ventana puede usar la cámara virtual y el teléfono.")
                Text("Si la acabas de cerrar, espera unos segundos y pulsa Reintentar.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onClose) { Text("Cerrar este aviso") }
                    OutlinedButton(onClick = onRetry) { Text("Reintentar") }
                }
            }
        }
    }
}

@Composable
private fun DesktopWindow(onClose: () -> Unit) {
    val assistant = remember { ConnectionAssistant(NativeUsbScanner, LocalAdbMonitor(), accessory = NativeAccessoryInspector).also { it.refresh() } }
    val model = remember { DesktopViewModel(NativeUsbHost(assistant), DesktopSecureStores.forCurrentPlatform(), uvcProvider = WindowsUvcCameras, webcams = WindowsWebcamSource(), virtualCamera = WindowsVirtualCameraOutput(), audio = JavaSoundAudioCapture(),
        segmenter = { NativeLibraries.load(); NativeLibraries.directory().let { OnnxPersonSegmenter(it.resolve(OnnxPersonSegmenter.FILE), it) } },
        faceReader = { NativeLibraries.load(); OnnxFaceReader(NativeLibraries.directory()) }, faceVault = DpapiFaceVault(), faceAlbum = DpapiFaceAlbum(), faceFinder = { NativeLibraries.load(); OnnxFaceFinder(NativeLibraries.directory(), OnnxFaceFinder.BACKGROUND_THRESHOLD) }, backgroundChoice = FileBackgroundChoice(), pictures = FileBackgroundPictures()).also { it.start(); it.enableVirtualCamera() } }
    var state by remember { mutableStateOf(model.state()) }
    var assistantState by remember { mutableStateOf(assistant.state()) }
    DisposableEffect(model) {
        val timer = javax.swing.Timer(33) { state = model.state(); assistantState = assistant.state() }.apply { start() }
        onDispose { timer.stop(); model.close() }
    }
    Window(onCloseRequest = { model.close(); onClose() }, title = "FaroLink Desktop ${BuildInfo.VERSION} · ${BuildInfo.ID}", icon = remember { AppIcon.render(256).toPainter() }) { FaroDesktopTheme(remember { windowsTextScale() }) { DesktopScreen(state, model, assistantState, assistant) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopScreen(state: DesktopUiState, model: DesktopViewModel, assistantState: AssistantState, assistant: ConnectionAssistant) {
    val scroll = rememberScrollState()
    val screen = when {
        state.session == com.farolink.protocol.SessionState.TRANSMITTING -> "monitor"
        state.selectedMode == ConnectionMode.UVC_WEBCAM -> "uvc"
        state.qrPayload.isNotEmpty() -> "pairing"
        else -> "intro"
    }
    LaunchedEffect(screen) { scroll.scrollTo(0) }
    val transmitting = state.session == com.farolink.protocol.SessionState.TRANSMITTING
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val padding = if (maxWidth < 600.dp) 16.dp else 20.dp
        // What the header, the margins and the PC audio notice leave free, so the whole image fits without scrolling.
        val videoHeight = max(200.dp, maxHeight - padding * 2 - 68.dp * LocalTextScale.current - if (state.audioInUse.isEmpty()) 0.dp else 60.dp * LocalTextScale.current)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll).padding(padding), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                DesktopHeader(model)
                if (state.audioInUse.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text("● Audio de la PC en uso por la grabación del teléfono: ${state.audioInUse}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = model::stopAudio) { IconLabel(DesktopIcons.MicOff, "Detener audio de la PC") }
                }
                when (screen) {
                    "monitor" -> ResponsivePanels(firstWeight = 1.7f, first = {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { VideoPane(state, videoHeight); SessionPane(state) }
                    }, second = { ControlsPane(state, model) })
                    "uvc" -> { UvcPane(state, model); ControlsPane(state, model) }
                    "pairing" -> { PairingPane(state, model); ControlsPane(state, model) }
                    else -> ResponsivePanels(firstWeight = 1.4f, first = { StartPane(state, model) }, second = { ControlsPane(state, model) })
                }
                if (screen != "uvc") {
                    FacesPane(state.faces, transmitting, model)
                    if (state.webcam != null) Unit
                    else if (transmitting) DeviceList(state, model)
                    else ResponsivePanels(first = { DeviceList(state, model) }, second = { ConnectionAssistantPane(assistantState, assistant, model) })
                }
            }
            VerticalScrollbar(adapter = rememberScrollbarAdapter(scroll), modifier = Modifier.fillMaxHeight().width(12.dp))
        }
    }
    if (transmitting) SessionBar(state.status, model)
    }
    state.authorization?.let { request -> AuthorizationDialog(request, model) }
    if (state.settingsVisible) SettingsDialog(state, model)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopHeader(model: DesktopViewModel) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(remember { AppIcon.render(64).toPainter() }, contentDescription = null, modifier = Modifier.size(32.dp * LocalTextScale.current))
            Text("FaroLink", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { model.showSettings(true) }) { IconLabel(DesktopIcons.Settings, "Ajustes") }
    }
}

/** Dark like the video that takes its place, so the camera state is the first thing seen in both. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPane(state: DesktopUiState, model: DesktopViewModel) {
    val linked = state.devices.isNotEmpty()
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.inverseSurface, contentColor = OnDark, shape = MaterialTheme.shapes.large) {
        Column(Modifier.heightIn(min = 340.dp).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Icon(DesktopIcons.Lens, contentDescription = null, modifier = Modifier.size(88.dp), tint = OnDarkQuiet)
            Text(if (state.connecting) "Conectando…" else "Cámara apagada", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(state.status, textAlign = TextAlign.Center)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val pair = { model.selectMode(ConnectionMode.SECURE_FAROLINK); model.generateQr() }
                if (state.connecting) OutlinedButton(onClick = model::resetConnection, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = OnDark)) { Text("Cancelar conexión") }
                else if (linked) {
                    DarkButton(DesktopIcons.Reconnect, "Reconectar teléfono vinculado", model::reconnect)
                    OutlinedButton(onClick = pair, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = OnDark)) { Text("Vincular otro teléfono") }
                } else DarkButton(DesktopIcons.Usb, "Vincular teléfono", pair)
            }
            Text("Todo viaja cifrado por el cable USB, sin red ni cuenta.", style = MaterialTheme.typography.bodySmall, color = OnDarkQuiet, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DarkButton(icon: ImageVector, text: String, onClick: () -> Unit) =
    Button(onClick, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF70D5AD), contentColor = Color(0xFF06281B))) { IconLabel(icon, text) }

private val OnDark = Color(0xFFE3EBE6)
private val OnDarkQuiet = Color(0xFFB0CCBC)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionAssistantPane(state: AssistantState, assistant: ConnectionAssistant, model: DesktopViewModel) {
    var details by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Asistente de conexión", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            state.checks.forEach { check ->
                val (icon, meaning) = when (check.status) {
                    CheckStatus.OK -> DesktopIcons.CheckOk to "Correcto"
                    CheckStatus.INFO -> DesktopIcons.CheckInfo to "Información"
                    CheckStatus.WARNING -> DesktopIcons.CheckWarning to "Aviso"
                    CheckStatus.PROBLEM -> DesktopIcons.CheckProblem to "Problema"
                }
                val color = if (check.status == CheckStatus.PROBLEM) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(icon, contentDescription = meaning, modifier = Modifier.size(18.dp * LocalTextScale.current), tint = color)
                        Text(check.title, fontWeight = FontWeight.SemiBold, color = color)
                    }
                    if (details || check.status == CheckStatus.WARNING || check.status == CheckStatus.PROBLEM) Text(check.advice, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (details) {
                HorizontalDivider()
                Text("Comprueba qué dispositivo USB se usará y por qué podría no conectar. Solo lee la lista de dispositivos; no abre ninguno hasta que pulses Comprobar teléfono.", style = MaterialTheme.typography.bodySmall)
                var showOtherDevices by remember { mutableStateOf(false) }
                val groups = assistantDeviceGroups(state.devices, state.selected, showOtherDevices)
                if (state.devices.isEmpty()) Text("No hay dispositivos USB en la lista. Pulsa Actualizar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                groups.visible.forEach { device ->
                    val selected = device.id == state.selected
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) { assistant.select(device.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.RadioButton(selected = selected, onClick = null)
                        Column(Modifier.weight(1f)) {
                            Text("${CompatibilityProfiles.label(device)} · ${device.id}", fontWeight = if (CompatibilityProfiles.isPhoneCandidate(device)) FontWeight.SemiBold else FontWeight.Normal)
                            Text(device.description.ifBlank { "Sin descripción" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (groups.otherCount > 0) {
                    TextButton(onClick = { showOtherDevices = !showOtherDevices }) {
                        Text(if (showOtherDevices) "Ocultar otros dispositivos" else "Ver otros dispositivos (${groups.otherCount})")
                    }
                }
            }
            if (state.notice.isNotEmpty()) StatusNotice(state.notice)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { model.resetConnection(); assistant.recover() }, enabled = !state.busy) { Text("Restablecer conexión") }
                TextButton(onClick = { details = !details }) { Text(if (details) "Ocultar diagnóstico" else "Ver diagnóstico") }
            }
            Text("Restablecer puede detener ADB de otras aplicaciones; conserva los teléfonos vinculados.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (details) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = assistant::refresh, enabled = !state.busy) { Text("Actualizar") }
                Button(onClick = assistant::probeSelected, enabled = !state.busy && state.selected != null) { Text("Comprobar teléfono") }
                if (state.adbRunning) OutlinedButton(onClick = assistant::closeAdb, enabled = !state.busy) { Text("Cerrar ADB") }
                OutlinedButton(onClick = {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(assistant.report("${BuildInfo.VERSION} · ${BuildInfo.ID}") + "\nHistorial de conexión\n" + model.connectionLog()), null)
                }) { Text("Copiar informe") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UvcPane(state: DesktopUiState, model: DesktopViewModel) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Webcams USB (UVC)", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Estas son las webcams que Windows ya reconoce, integradas o conectadas por USB. Elige una para usarla con el fondo, los rostros y la cámara FaroLink. No se enciende hasta que pulses Usar.")
            StatusNotice(if (state.webcam != null) state.status else state.uvcStatus)
            if (state.uvcCameras.isEmpty() && !state.uvcBusy) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text("Conecta una webcam USB y pulsa Actualizar detección. Con Android 14 o posterior, algunos teléfonos también pueden aparecer aquí si eliges Webcam en sus Preferencias USB.", modifier = Modifier.padding(18.dp))
                }
            } else {
                state.uvcCameras.forEach { camera ->
                    Card(Modifier.fillMaxWidth()) {
                        FlowRow(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(camera.displayName, fontWeight = FontWeight.SemiBold)
                            Button(onClick = { model.useWebcam(camera.id) }, enabled = !state.connecting, modifier = Modifier.semantics { contentDescription = "Usar ${camera.displayName}" }) { Text("Usar") }
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.connecting) OutlinedButton(onClick = model::disconnect) { Text("Cancelar") }
                OutlinedButton(onClick = model::refreshUvc, enabled = !state.uvcBusy && !state.connecting) { Text("Actualizar detección") }
                OutlinedButton(onClick = { model.selectMode(ConnectionMode.SECURE_FAROLINK) }) { Text("Volver al modo seguro") }
            }
        }
    }
}

@Composable
private fun PairingPane(state: DesktopUiState, model: DesktopViewModel) {
    ResponsivePanels(first = {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Escanea este código", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                QrCode(state.qrPayload)
                Text("Código temporal · vence en 5 minutos", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Huella: ${state.qrFingerprint.chunked(4).joinToString(" ")}", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = model::generateQr) { Text("Generar otro código") }
                OutlinedButton(onClick = model::disconnect) { Text("Cancelar conexión") }
            }
        }
    }, second = {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Esperando teléfono", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Cuando el teléfono valide el QR y se conecte por USB, FaroLink pedirá permiso aquí.")
                StatusNotice(state.status)
                HorizontalDivider()
                Text("Tu privacidad", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("La cámara permanece apagada hasta que elijas Permitir.")
            }
        }
    })
}

/** Always in sight: that the camera is on, what is happening and how to stop it. */
@Composable
private fun SessionBar(status: String, model: DesktopViewModel) {
    val active: @Composable () -> Unit = {
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, shape = MaterialTheme.shapes.small) {
            Text("● Cámara activa", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontWeight = FontWeight.SemiBold)
        }
    }
    val stop: @Composable () -> Unit = { Button(onClick = model::disconnect, modifier = Modifier.heightIn(min = 48.dp)) { IconLabel(DesktopIcons.Stop, "Desconectar") } }
    HorizontalDivider()
    BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 20.dp, vertical = 10.dp)) {
        if (maxWidth >= 600.dp * LocalTextScale.current) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            active(); Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); stop()
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { active(); Text(status, style = MaterialTheme.typography.bodyMedium); stop() }
    }
}

/** Width divided by height of the image as it is shown; 16:9 until the first one arrives. */
internal fun previewAspect(rgba: ByteArray?, rotation: Int): Float {
    if (rgba == null || rgba.size < 8) return 16f / 9f
    val data = ByteBuffer.wrap(rgba)
    val width = data.int; val height = data.int
    if (width <= 0 || height <= 0) return 16f / 9f
    return if (rotation == 90 || rotation == 270) height.toFloat() / width else width.toFloat() / height
}

@Composable
private fun VideoPane(state: DesktopUiState, videoHeight: Dp) {
    val aspect = previewAspect(state.rgba, state.videoRotation)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.inverseSurface), contentAlignment = Alignment.Center) {
        val height = min(videoHeight, maxWidth / aspect)
        Box(Modifier.size(height * aspect, height).testTag("video"), contentAlignment = Alignment.Center) {
            if (state.rgba == null) Text("Esperando imagen…", color = OnDarkQuiet) else { RgbaPreview(state.rgba, state.videoRotation); FaceMarks(state.faces.marks) }
        }
    }
}

@Composable
private fun SessionPane(state: DesktopUiState) {
    var details by remember { mutableStateOf(false) }
    fun Double.fps() = "%.1f".format(java.util.Locale.ROOT, this) + " fps"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Sesión actual", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Recibidos: ${state.receivedFps.fps()}" + if (state.backgroundBlur || state.backgroundImage) " · ${if (state.backgroundImage) "Con tu imagen" else "Con desenfoque"}: ${state.backgroundFps.fps()}" else "", style = MaterialTheme.typography.bodySmall)
            if (state.webcam == null) Text(if (state.audioInUse.isEmpty()) "Audio de la PC: desactivado" else "Audio de la PC: en uso", style = MaterialTheme.typography.bodySmall)
            if (details) {
                Text("Fotogramas: ${state.framesReceived} · Promedio: ${state.averageReceivedFps.fps()}", style = MaterialTheme.typography.bodySmall)
                Text("Pausas de más de 2 s: ${state.freezes} · Mayor pausa: ${state.longestGapMillis} ms", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { details = !details }) { Text(if (details) "Ocultar detalles" else "Ver detalles") }
        }
    }
}

@Composable
private fun ResponsivePanels(firstWeight: Float = 1f, secondWeight: Float = 1f, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 700.dp * LocalTextScale.current) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) { first(); second() }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.weight(firstWeight)) { first() }
                Box(Modifier.weight(secondWeight)) { second() }
            }
        }
    }
}

/** The same start that the permission request shows. */
private fun com.farolink.protocol.PairedDevice.shortFingerprint() = publicKeyFingerprint.take(24) + if (publicKeyFingerprint.length > 24) "…" else ""

@Composable
private fun DeviceList(state: DesktopUiState, model: DesktopViewModel) {
    var forgetting by remember { mutableStateOf<com.farolink.protocol.PairedDevice?>(null) }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Teléfonos vinculados", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (state.devices.isEmpty()) Text("Aún no hay ninguno. Vincula uno con un código QR.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.devices.forEach { device ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(device.displayName, fontWeight = FontWeight.SemiBold)
                    Text(if (device.automaticallyApprove) "Se conecta sin pedir permiso" else "Pide permiso en cada sesión", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Huella: ${device.shortFingerprint()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Reinstalling the phone app leaves two entries with the same name; only the fingerprint tells them apart.
                val label = if (state.devices.count { it.displayName == device.displayName } > 1) "${device.displayName}, huella ${device.shortFingerprint()}" else device.displayName
                TextButton(onClick = { forgetting = device }, modifier = Modifier.semantics { contentDescription = "Olvidar $label" }) { Text("Olvidar") }
            }
        }
        if (state.session != com.farolink.protocol.SessionState.TRANSMITTING) TextButton(onClick = { model.selectMode(ConnectionMode.UVC_WEBCAM) }) { Text("Ver webcams USB") }
    } }
    forgetting?.let { device ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("¿Olvidar ${device.displayName}?") },
            text = { Text("Huella: ${device.shortFingerprint()}\n\nSi está transmitiendo, la cámara se detendrá. Para volver a usar este teléfono tendrás que escanear un QR nuevo.", Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { Button(onClick = { forgetting = null; model.forget(device.id) }) { Text("Olvidar teléfono") } },
            dismissButton = { OutlinedButton(onClick = { forgetting = null }) { Text("Cancelar") } },
        )
    }
}

/** The text already names the action, so the icon stays silent for screen readers. */
@Composable
private fun IconLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp * LocalTextScale.current))
    Text(text, modifier = Modifier.padding(start = 8.dp))
}

@Composable
private fun StatusNotice(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Text(text, modifier = Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AuthorizationDialog(request: AuthorizationRequest, model: DesktopViewModel) {
    var rememberDevice by remember(request.sessionId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { model.decideAuthorization(false, false, request.sessionId) },
        title = { Text("¿Permitir la cámara de ${request.deviceName}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Huella: ${request.fingerprint.take(24)}…")
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(rememberDevice, role = Role.Checkbox) { rememberDevice = it }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(rememberDevice, onCheckedChange = null); Text("Recordar este dispositivo")
                }
            }
        },
        confirmButton = { Button(onClick = { model.decideAuthorization(true, rememberDevice, request.sessionId) }) { Text("Permitir") } },
        dismissButton = { OutlinedButton(onClick = { model.decideAuthorization(false, false, request.sessionId) }) { Text("Rechazar") } },
    )
}

@Composable
private fun SettingsDialog(state: DesktopUiState, model: DesktopViewModel) {
    var pcName by remember { mutableStateOf(state.pcName) }
    AlertDialog(
        onDismissRequest = { model.showSettings(false) },
        title = { Text("Ajustes") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { OutlinedTextField(value = pcName, onValueChange = { pcName = it.take(48) }, label = { Text("Nombre de la PC") }, singleLine = true); Text("Los teléfonos vinculados se guardan cifrados en esta PC."); Text("FaroLink Desktop ${BuildInfo.VERSION} · Compilación ${BuildInfo.ID}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
        confirmButton = { Button(onClick = { model.setPcName(pcName); model.showSettings(false) }) { Text("Guardar") } },
    )
}

/** Every role that Desktop shows is set: the ones left out fall back to the lilac tones of Material. Amber means that the camera is on. */
private val FaroDesktopLight = lightColorScheme(
    primary = Color(0xFF126B4D), primaryContainer = Color(0xFFD7F3E3), secondaryContainer = Color(0xFFE0EEE5), onSecondaryContainer = Color(0xFF15211B),
    tertiaryContainer = Color(0xFFFFE3A3), onTertiaryContainer = Color(0xFF3D2B00),
    background = Color(0xFFF8FBF8), onBackground = Color(0xFF15211B), surface = Color(0xFFF8FBF8), onSurface = Color(0xFF15211B),
    surfaceVariant = Color(0xFFE8F0EA), onSurfaceVariant = Color(0xFF4D6357), inverseSurface = Color(0xFF101715),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF0F5F1), surfaceContainer = Color(0xFFEBF2ED),
    surfaceContainerHigh = Color(0xFFE8F0EA), surfaceContainerHighest = Color(0xFFE2EBE5),
    outline = Color(0xFF6B7F74), outlineVariant = Color(0xFFC8D6CC), error = Color(0xFFB3261E),
)

@Composable
internal fun FaroDesktopTheme(textScale: Float = 1f, content: @Composable () -> Unit) = CompositionLocalProvider(LocalTextScale provides textScale) {
    MaterialTheme(colorScheme = FaroDesktopLight, typography = remember(textScale) { Typography().scaled(textScale) }, content = content)
}

@Composable
private fun QrCode(value: String) {
    val matrix = remember(value) { MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 41, 41) }
    Canvas(Modifier.sizeIn(maxWidth = 220.dp).fillMaxWidth().aspectRatio(1f).semantics { contentDescription = "Código QR para vincular el teléfono" }) {
        drawRect(Color.White)
        val cell = size.width / matrix.width
        for (x in 0 until matrix.width) for (y in 0 until matrix.height) if (matrix[x, y]) {
            drawRect(Color.Black, topLeft = androidx.compose.ui.geometry.Offset(x * cell, y * cell), size = androidx.compose.ui.geometry.Size(cell, cell))
        }
    }
}

@Composable
private fun RgbaPreview(bytes: ByteArray, rotation: Int) {
    val image = remember(bytes) {
        val data = ByteBuffer.wrap(bytes)
        val width = data.int; val height = data.int
        require(width in 1..1920 && height in 1..1080 && bytes.size == 8 + width * height * 4)
        org.jetbrains.skia.Image.makeRaster(org.jetbrains.skia.ImageInfo(width, height, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE), bytes.copyOfRange(8, bytes.size), width * 4)
    }
    DisposableEffect(image) { onDispose { image.close() } }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val portrait = rotation == 90 || rotation == 270
        val visualWidth = if (portrait) image.height else image.width
        val visualHeight = if (portrait) image.width else image.height
        val scale = minOf(maxWidth.value / visualWidth, maxHeight.value / visualHeight)
        Image(image.toComposeImageBitmap(), "Imagen de la cámara", Modifier.requiredSize((image.width * scale).dp, (image.height * scale).dp).graphicsLayer(rotationZ = rotation.toFloat()), filterQuality = FilterQuality.Medium)
    }
}
