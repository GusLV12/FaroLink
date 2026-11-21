package com.farolink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farolink.app.CameraFacing
import com.farolink.app.FaroLinkViewModel
import com.farolink.protocol.SessionReducer
import com.farolink.protocol.SessionState
import com.farolink.protocol.UvcCompatibility
import android.content.Intent
import android.provider.Settings

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun FaroLinkAndroidApp(viewModel: FaroLinkViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    FaroLinkTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Column { Text("FaroLink ${com.farolink.protocol.BuildInfo.VERSION}", fontWeight = FontWeight.SemiBold); Text(com.farolink.protocol.BuildInfo.ID, style = MaterialTheme.typography.labelSmall) } },
                    actions = { OutlinedButton(onClick = { viewModel.showSettings(true) }) { Text("Ajustes") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
        ) { padding ->
            when {
                state.modePickerVisible -> ConnectionModeScreen(
                    compatibility = state.uvcCompatibility,
                    onSecure = viewModel::chooseSecureMode,
                    onUvc = viewModel::chooseUvcMode,
                    onCancel = { viewModel.showModePicker(false) },
                )
                state.uvcNoticeVisible -> UvcNoticeScreen(onConfirm = viewModel::confirmUvcNotice, onCancel = viewModel::dismissUvcNotice)
                state.uvcGuideVisible -> UvcGuideScreen(
                    compatibility = state.uvcCompatibility,
                    onOpenSettings = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    },
                    onClose = viewModel::closeUvcGuide,
                )
                state.scannerVisible -> QrScannerScreen(
                    onQr = viewModel::qrScanned,
                    onCancel = { viewModel.showScanner(false) },
                )
                state.settingsVisible -> SettingsScreen(
                    state = state,
                    onClose = { viewModel.showSettings(false) },
                    onFacing = viewModel::setFacing,
                    onDeviceName = viewModel::setDeviceName,
                )
                else -> HomeScreen(state.session, state.message, state.fingerprint, state.pairedFingerprint, state.sessionId, state.cameraFacing, viewModel, onConnect = { viewModel.showModePicker(true) }, onStop = viewModel::stop, modifier = Modifier.padding(padding))
            }
        }
        if (state.confirmFingerprint) androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::stop,
            title = { Text("Confirma la identidad de la PC") },
            text = { Text("Compara la huella completa con Desktop:\n${state.fingerprint?.chunked(4)?.joinToString(" ")}") },
            confirmButton = { Button(onClick = viewModel::confirmFingerprint) { Text("Coincide, conectar") } },
            dismissButton = { TextButton(onClick = viewModel::stop) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun HomeScreen(
    session: SessionState,
    message: String,
    fingerprint: String?,
    pairedFingerprint: String?,
    sessionId: Long,
    facing: CameraFacing,
    model: FaroLinkViewModel,
    onConnect: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Cámara privada,\nsin red.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text("Conecta por USB. La cámara solo se activa cuando la PC lo permite.", style = MaterialTheme.typography.bodyLarge)

        StatusCard(session, message, fingerprint)

        if (SessionReducer.mayOpenCamera(session)) {
            Text("Vista previa", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                Text("● Cámara activa", color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold)
            }
            StreamingCamera(model, facing, sessionId)
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Cómo funciona", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("1. Muestra el QR en FaroLink Desktop.\n2. Escanéalo aquí.\n3. Conecta el cable USB y espera la aprobación.")
                }
            }
        }

        Spacer(Modifier.weight(1f))
        Button(onClick = onConnect, enabled = session in listOf(SessionState.UNPAIRED, SessionState.DISCONNECTED, SessionState.REJECTED, SessionState.FAILED), modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Elegir modo de conexión") }
        if (pairedFingerprint != null && !SessionReducer.mayOpenCamera(session)) {
            OutlinedButton(onClick = model::reconnect, modifier = Modifier.fillMaxWidth()) { Text("Reconectar con PC vinculada") }
            TextButton(onClick = model::forgetPc) { Text("Olvidar PC") }
        }
        if (session != SessionState.UNPAIRED && session != SessionState.DISCONNECTED) {
            OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Detener transmisión") }
        }
    }
}

@Composable
private fun ConnectionModeScreen(compatibility: UvcCompatibility, onSecure: () -> Unit, onUvc: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Elige cómo conectar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("La elección se realiza en cada sesión.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Modo seguro FaroLink", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Vinculación QR, cable USB y aprobación obligatoria en la PC.")
                Button(onClick = onSecure, modifier = Modifier.fillMaxWidth()) { Text("Usar modo seguro") }
            }
        }
        Card {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Webcam UVC", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                when (compatibility) {
                    UvcCompatibility.Available -> Text("Usa la función Webcam del sistema Android. Windows la verá como una cámara estándar.")
                    is UvcCompatibility.UnsupportedAndroid -> Text("No disponible en este teléfono: requiere Android 14 o posterior y soporte del fabricante.")
                }
                OutlinedButton(onClick = onUvc, enabled = compatibility is UvcCompatibility.Available, modifier = Modifier.fillMaxWidth()) { Text("Usar webcam UVC") }
            }
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }
}

@Composable
private fun UvcNoticeScreen(onConfirm: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Antes de continuar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Text("Windows expondrá una webcam estándar. FaroLink no controla qué otra app puede abrirla.", modifier = Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onErrorContainer)
        }
        Text("Usa este modo solo si aceptas que Zoom, Discord u otras aplicaciones puedan seleccionar la cámara mientras el modo Webcam esté activo.")
        Spacer(Modifier.weight(1f))
        Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth()) { Text("Entiendo, continuar") }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Volver al modo seguro") }
    }
}

@Composable
private fun UvcGuideScreen(compatibility: UvcCompatibility, onOpenSettings: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Activar webcam USB", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        if (compatibility is UvcCompatibility.Available) {
            Text("1. Conecta un cable USB‑C de datos a la PC.\n2. Abre Ajustes y busca Preferencias USB.\n3. Selecciona Webcam.\n4. Regresa a FaroLink Desktop y busca la cámara.")
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Abrir ajustes del sistema") }
        } else {
            Text("Este Android no cumple la versión mínima para la guía UVC. Usa el modo seguro FaroLink.")
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Cerrar") }
    }
}

@Composable
private fun StatusCard(session: SessionState, message: String, fingerprint: String?) {
    val active = session == SessionState.TRANSMITTING
    val container = if (active) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (active) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Card(colors = CardDefaults.cardColors(containerColor = container)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = {}, label = { Text(session.label()) })
            Text(message, color = content, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (fingerprint != null) Text("Huella de PC: ${fingerprint.chunked(4).take(3).joinToString(" ")}…", color = content, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SettingsScreen(state: com.farolink.app.AndroidUiState, onClose: () -> Unit, onFacing: (CameraFacing) -> Unit, onDeviceName: (String) -> Unit) {
    var name by remember { mutableStateOf(state.deviceName) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ajustes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Cámara", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = state.cameraFacing == CameraFacing.BACK, onClick = { onFacing(CameraFacing.BACK) }, label = { Text("Trasera") })
            FilterChip(selected = state.cameraFacing == CameraFacing.FRONT, onClick = { onFacing(CameraFacing.FRONT) }, label = { Text("Frontal") })
        }
        ListItem(headlineContent = { Text("Resolución") }, supportingContent = { Text("Automática · configurable próximamente") })
        HorizontalDivider()
        Text("Privacidad", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ListItem(headlineContent = { Text("Micrófono") }, supportingContent = { Text("Desactivado en esta versión") })
        ListItem(headlineContent = { Text("Dispositivos recordados") }, supportingContent = { Text("Se administran desde FaroLink Desktop") })
        HorizontalDivider()
        OutlinedTextField(value = name, onValueChange = { name = it.take(48) }, label = { Text("Nombre del teléfono") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.weight(1f))
        Button(onClick = { onDeviceName(name); onClose() }, modifier = Modifier.fillMaxWidth()) { Text("Guardar y volver") }
    }
}

private fun SessionState.label(): String = when (this) {
    SessionState.UNPAIRED -> "Sin vincular"
    SessionState.QR_VALIDATED -> "QR validado"
    SessionState.USB_CONNECTED -> "USB conectado"
    SessionState.AWAITING_APPROVAL -> "Esperando aprobación"
    SessionState.APPROVED -> "Aprobado"
    SessionState.REJECTED -> "Rechazado"
    SessionState.TRANSMITTING -> "Transmitiendo"
    SessionState.DISCONNECTED -> "Desconectado"
    SessionState.FAILED -> "Error de seguridad"
}
