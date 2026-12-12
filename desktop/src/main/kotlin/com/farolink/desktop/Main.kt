package com.farolink.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.farolink.desktop.usb.AoaResult
import com.farolink.desktop.usb.AssistantState
import com.farolink.desktop.usb.CheckStatus
import com.farolink.desktop.usb.CompatibilityProfiles
import com.farolink.desktop.usb.ConnectionAssistant
import com.farolink.desktop.usb.LocalAdbMonitor
import com.farolink.desktop.usb.NativeUsbHost
import com.farolink.desktop.usb.NativeUsbScanner
import com.farolink.desktop.usb.WindowsVirtualCameraOutput
import java.nio.ByteBuffer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.farolink.protocol.ConnectionMode
import com.farolink.protocol.BuildInfo

fun main() = application {
    val assistant = remember { ConnectionAssistant(NativeUsbScanner, LocalAdbMonitor()).also { it.refresh() } }
    val model = remember { DesktopViewModel(NativeUsbHost(assistant), DesktopSecureStores.forCurrentPlatform(), virtualCamera = WindowsVirtualCameraOutput(), audio = JavaSoundAudioCapture()).also { it.start(); it.enableVirtualCamera() } }
    var state by remember { mutableStateOf(model.state()) }
    var assistantState by remember { mutableStateOf(assistant.state()) }
    DisposableEffect(model) {
        val timer = javax.swing.Timer(33) { state = model.state(); assistantState = assistant.state() }.apply { start() }
        onDispose { timer.stop(); model.close() }
    }
    Window(onCloseRequest = { model.close(); exitApplication() }, title = "FaroLink Desktop ${BuildInfo.VERSION} · ${BuildInfo.ID}") { FaroDesktopTheme { DesktopScreen(state, model, assistantState, assistant) } }
}

@Composable
private fun DesktopScreen(state: DesktopUiState, model: DesktopViewModel, assistantState: AssistantState, assistant: ConnectionAssistant) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        DesktopHeader(state, model)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.virtualCameraEnabled) OutlinedButton(onClick = model::disableVirtualCamera) { Text("Desactivar cámara virtual") }
            else Button(onClick = model::enableVirtualCamera, enabled = !state.virtualCameraBusy) { Text("Activar cámara virtual") }
            Text(state.virtualCameraStatus, style = MaterialTheme.typography.bodySmall)
        }
        if (state.audioInUse.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("● Audio de la PC en uso por la grabación del teléfono: ${state.audioInUse}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = model::stopAudio) { Text("Detener audio de la PC") }
        }
        when {
            state.session == com.farolink.protocol.SessionState.TRANSMITTING -> MonitorPane(state, model)
            state.selectedMode == ConnectionMode.UVC_WEBCAM -> UvcPane(state, model)
            state.qrPayload.isNotEmpty() -> { PairingPane(state, model); ConnectionAssistantPane(assistantState, assistant) }
            else -> { PairingIntro(state, model); ConnectionAssistantPane(assistantState, assistant) }
        }
    }
    state.authorization?.let { request -> AuthorizationDialog(request, model) }
    if (state.settingsVisible) SettingsDialog(state, model)
}

@Composable
private fun DesktopHeader(state: DesktopUiState, model: DesktopViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column {
            Text("FaroLink Desktop ${BuildInfo.VERSION}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("USB · Compilación ${BuildInfo.ID}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        AssistChip(onClick = {}, label = { Text(if (state.session == com.farolink.protocol.SessionState.TRANSMITTING) "● Cámara activa" else "● Cámara apagada") })
        Spacer(Modifier.width(12.dp))
        OutlinedButton(onClick = { model.showSettings(true) }) { Text("Ajustes") }
    }
}

@Composable
private fun PairingIntro(state: DesktopUiState, model: DesktopViewModel) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Vincula un teléfono", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Genera un código temporal, escanéalo con FaroLink Android y conecta el cable USB. No se usa Wi‑Fi ni una cuenta.", style = MaterialTheme.typography.bodyLarge)
            StatusNotice(state.status)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { model.selectMode(ConnectionMode.SECURE_FAROLINK); model.generateQr() }, modifier = Modifier.height(48.dp)) { Text("Modo seguro FaroLink") }
                OutlinedButton(onClick = model::reconnect, modifier = Modifier.height(48.dp)) { Text("Reconectar teléfono vinculado") }
            }
        }
    }
    DeviceList(state, model)
}

@Composable
private fun ConnectionAssistantPane(state: AssistantState, assistant: ConnectionAssistant) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Asistente de conexión", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("Comprueba qué dispositivo USB se usará y por qué podría no conectar. Solo lee la lista de dispositivos; no abre ninguno hasta que pulses Comprobar teléfono.", style = MaterialTheme.typography.bodySmall)
            val phones = state.devices.filter(CompatibilityProfiles::isPhoneCandidate)
            val others = state.devices.filterNot(CompatibilityProfiles::isPhoneCandidate)
            if (state.devices.isEmpty()) Text("No hay dispositivos USB en la lista. Pulsa Actualizar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            (phones + others).forEach { device ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = device.id == state.selected, onClick = { assistant.select(device.id) })
                    Column(Modifier.weight(1f)) {
                        Text("${CompatibilityProfiles.label(device)} · ${device.id}", fontWeight = if (device in phones) FontWeight.SemiBold else FontWeight.Normal)
                        Text(device.description.ifBlank { "Sin descripción" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider()
            state.checks.forEach { check ->
                val mark = when (check.status) { CheckStatus.OK -> "✔"; CheckStatus.INFO -> "ℹ"; CheckStatus.WARNING -> "⚠"; CheckStatus.PROBLEM -> "✖" }
                val color = if (check.status == CheckStatus.PROBLEM) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Column {
                    Text("$mark ${check.title}", fontWeight = FontWeight.SemiBold, color = color)
                    Text(check.advice, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.notice.isNotEmpty()) StatusNotice(state.notice)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = assistant::refresh, enabled = !state.busy) { Text("Actualizar") }
                Button(onClick = assistant::probeSelected, enabled = !state.busy && state.selected != null) { Text("Comprobar teléfono") }
                if (state.adbRunning) OutlinedButton(onClick = assistant::closeAdb, enabled = !state.busy) { Text("Cerrar ADB") }
                OutlinedButton(onClick = {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(assistant.report("${BuildInfo.VERSION} · ${BuildInfo.ID}")), null)
                }) { Text("Copiar informe") }
            }
        }
    }
}

@Composable
private fun UvcPane(state: DesktopUiState, model: DesktopViewModel) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Webcam UVC", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Este modo usa la webcam estándar expuesta por Android. No hay QR ni autorización FaroLink: cualquier aplicación con permiso de cámara puede seleccionarla.")
            StatusNotice(state.uvcStatus)
            if (state.uvcCameras.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text("Conecta el cable de datos, abre Preferencias USB en el teléfono y selecciona Webcam. Después actualiza la detección.", modifier = Modifier.padding(18.dp))
                }
            } else {
                state.uvcCameras.forEach { camera ->
                    Card(Modifier.fillMaxWidth()) { Text(camera.displayName, modifier = Modifier.padding(18.dp), fontWeight = FontWeight.SemiBold) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = model::refreshUvc) { Text("Actualizar detección") }
                OutlinedButton(onClick = { model.selectMode(ConnectionMode.SECURE_FAROLINK) }) { Text("Volver al modo seguro") }
            }
        }
    }
}

@Composable
private fun PairingPane(state: DesktopUiState, model: DesktopViewModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        ElevatedCard(Modifier.weight(1f)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Escanea este código", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                QrCode(state.qrPayload)
                Text("Código temporal · vence en 5 minutos", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Huella: ${state.qrFingerprint.chunked(4).joinToString(" ")}", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = model::generateQr) { Text("Generar otro código") }
                OutlinedButton(onClick = model::disconnect) { Text("Cancelar conexión") }
            }
        }
        Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Esperando teléfono", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Cuando el teléfono valide el QR y se conecte por USB, FaroLink pedirá permiso aquí.")
                StatusNotice(state.status)
                HorizontalDivider()
                Text("Tu privacidad", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("La cámara permanece apagada hasta que elijas Permitir.")
            }
        }
    }
    DeviceList(state, model)
}

@Composable
private fun MonitorPane(state: DesktopUiState, model: DesktopViewModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        ElevatedCard(Modifier.weight(1.7f)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
                    state.rgba?.let { RgbaPreview(it, state.videoRotation) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("● Vídeo local cifrado · USB", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Button(onClick = model::disconnect) { Text("Desconectar") }
                }
            }
        }
        Card(Modifier.weight(.8f)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Sesión actual", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(state.status)
                Text("Fotogramas recibidos: ${state.framesReceived}")
                Text("FPS recibidos: ${"%.1f".format(java.util.Locale.ROOT, state.receivedFps)}")
                Text("Promedio: ${"%.1f".format(java.util.Locale.ROOT, state.averageReceivedFps)} fps · Pausas >2 s: ${state.freezes} · Mayor pausa: ${state.longestGapMillis} ms")
                HorizontalDivider()
                Text("La cámara está activa únicamente durante esta sesión.")
                Text("Audio: desactivado", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DeviceList(state: DesktopUiState, model: DesktopViewModel) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Dispositivos vinculados", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (state.devices.isEmpty()) Text("Aún no hay dispositivos recordados.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.devices.forEach { device ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(device.displayName)
                    Text(if (device.automaticallyApprove) "Autorización automática activada" else "Pedir permiso en cada sesión", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { model.forget(device.id) }) { Text("Olvidar") }
            }
        }
    }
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
        text = { Column { Text("Huella: ${request.fingerprint.take(24)}…"); Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(rememberDevice, { rememberDevice = it }); Text("Recordar este dispositivo") } } },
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
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { OutlinedTextField(value = pcName, onValueChange = { pcName = it.take(48) }, label = { Text("Nombre de la PC") }, singleLine = true); Text("Los dispositivos recordados se guardan solo en almacenamiento seguro.") } },
        confirmButton = { Button(onClick = { model.setPcName(pcName); model.showSettings(false) }) { Text("Guardar") } },
    )
}

private val FaroDesktopLight = lightColorScheme(primary = Color(0xFF126B4D), primaryContainer = Color(0xFFD7F3E3), secondaryContainer = Color(0xFFE0EEE5), surface = Color(0xFFF8FBF8), surfaceVariant = Color(0xFFE8F0EA), error = Color(0xFFB3261E))

@Composable
private fun FaroDesktopTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = FaroDesktopLight, content = content)

@Composable
private fun QrCode(value: String) {
    val matrix = remember(value) { MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 41, 41) }
    Canvas(Modifier.size(220.dp)) {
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
        Image(image.toComposeImageBitmap(), "Cámara del teléfono", Modifier.requiredSize((image.width * scale).dp, (image.height * scale).dp).graphicsLayer(rotationZ = rotation.toFloat()))
    }
}
