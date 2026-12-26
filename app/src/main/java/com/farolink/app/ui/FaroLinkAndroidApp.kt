package com.farolink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.annotation.DrawableRes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farolink.app.CameraFacing
import com.farolink.app.R
import com.farolink.app.AudioMode
import com.farolink.app.FaroLinkViewModel
import com.farolink.app.LinkedPc
import com.farolink.app.LinkedPcs
import com.farolink.protocol.SessionReducer
import com.farolink.protocol.SessionState
import com.farolink.protocol.UvcCompatibility
import com.farolink.protocol.VideoProfile
import android.content.Intent
import android.provider.Settings
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun FaroLinkAndroidApp(viewModel: FaroLinkViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val live = state.cameraScreenVisible
    val view = LocalView.current
    LaunchedEffect(live) {
        val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = !live; isAppearanceLightNavigationBars = !live }
    }
    FaroLinkTheme(dark = live) {
        Scaffold(
            topBar = {
                if (!live) TopAppBar(
                    title = { Column { Text("FaroLink ${com.farolink.protocol.BuildInfo.VERSION}", fontWeight = FontWeight.SemiBold); Text(com.farolink.protocol.BuildInfo.ID, style = MaterialTheme.typography.labelSmall) } },
                    actions = { OutlinedButton(onClick = { viewModel.showSettings(true) }) { ActionIcon(R.drawable.ic_action_settings); Text("Ajustes") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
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
                else -> HomeScreen(state.session, state.message, state.fingerprint, state.linkedPcs, state.sessionId, state.cameraFacing, viewModel, onConnect = { viewModel.showModePicker(true) }, onStop = viewModel::stop, capturedFps = state.capturedFps, encodedFps = state.encodedFps, profiles = state.profiles, selectedProfile = state.selectedProfile, profilePending = state.profilePending, profileStatus = state.profileStatus, sentFps = state.sentFps)
            }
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
    linkedPcs: List<LinkedPc>,
    sessionId: Long,
    facing: CameraFacing,
    model: FaroLinkViewModel,
    onConnect: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    capturedFps: Double = 0.0,
    encodedFps: Double = 0.0, sentFps: Double = 0.0,
    profiles: List<VideoProfile> = emptyList(), selectedProfile: VideoProfile = VideoProfile.DEFAULT,
    profilePending: Boolean = false, profileStatus: String = "",
) {
    if (SessionReducer.mayOpenCamera(session)) {
        StreamingScreen(session, message, sessionId, facing, model, onStop, modifier, capturedFps, encodedFps, profiles, selectedProfile, profilePending, profileStatus, sentFps)
        return
    }
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        val horizontal = maxWidth > maxHeight && maxWidth >= 480.dp
        if (horizontal) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HomeOverview(session, message, fingerprint)
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeActions(session, linkedPcs, model, onConnect, onStop, profiles, selectedProfile, profilePending, profileStatus)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HomeOverview(session, message, fingerprint)
                HomeActions(session, linkedPcs, model, onConnect, onStop, profiles, selectedProfile, profilePending, profileStatus)
            }
        }
    }
}

@Composable
private fun HomeOverview(session: SessionState, message: String, fingerprint: String?) {
    Text("Cámara privada, sin red.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Conecta por USB. La cámara solo se activa cuando la PC lo permite.", style = MaterialTheme.typography.bodyMedium)
    StatusCard(session, message, fingerprint)
}

@Composable
private fun HomeActions(session: SessionState, linkedPcs: List<LinkedPc>, model: FaroLinkViewModel, onConnect: () -> Unit, onStop: () -> Unit, profiles: List<VideoProfile>, selectedProfile: VideoProfile, profilePending: Boolean, profileStatus: String) {
    ProfilePicker(profiles, selectedProfile, profilePending, profileStatus, model::selectProfile, model::refreshProfiles)
    Button(onClick = onConnect, enabled = session in listOf(SessionState.UNPAIRED, SessionState.DISCONNECTED, SessionState.REJECTED, SessionState.FAILED), modifier = Modifier.fillMaxWidth()) { ActionIcon(R.drawable.ic_action_usb); Text("Elegir modo de conexión") }
    if (linkedPcs.isNotEmpty()) LinkedPcList(linkedPcs, model::reconnect, model::renamePc, model::forgetPc)
    if (session != SessionState.UNPAIRED && session != SessionState.DISCONNECTED) {
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { ActionIcon(R.drawable.ic_action_stop); Text("Detener transmisión") }
    }
}

/** The fingerprint is shown because the name is only a label that the user can change. */
@Composable
internal fun LinkedPcList(pcs: List<LinkedPc>, onReconnect: (String) -> Unit, onRename: (String, String) -> Unit, onForget: (String) -> Unit) {
    Text(if (pcs.size == 1) "PC vinculada" else "PC vinculadas (${pcs.size})", style = MaterialTheme.typography.titleMedium)
    pcs.forEach { pc ->
        key(pc.pin) {
            Column(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { onReconnect(pc.pin) }, modifier = Modifier.fillMaxWidth()) { ActionIcon(R.drawable.ic_action_reconnect); Text(if (pcs.size == 1) "Reconectar con PC vinculada" else "Reconectar con ${pc.name}") }
                Text("${pc.name} · Huella: ${pc.pin.chunked(4).take(3).joinToString(" ")}…", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RenamePcButton(pc.name) { onRename(pc.pin, it) }
                    ForgetPcButton(pc.name) { onForget(pc.pin) }
                }
            }
        }
    }
}

@Composable
private fun RenamePcButton(name: String, onRename: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var value by rememberSaveable(name) { mutableStateOf(name) }
    TextButton(onClick = { value = name; editing = true }, modifier = Modifier.semantics { contentDescription = "Cambiar nombre de $name" }) { Text("Cambiar nombre") }
    if (editing) androidx.compose.material3.AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Nombre de la PC") },
        text = { OutlinedTextField(value = value, onValueChange = { value = it.take(LinkedPcs.MAX_NAME) }, label = { Text("Nombre") }, singleLine = true) },
        confirmButton = { Button(onClick = { editing = false; onRename(value) }, enabled = value.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancelar") } },
    )
}

/** Forgetting deletes the pairing, so it asks first, as Desktop does. */
@Composable
internal fun ForgetPcButton(name: String, onForget: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }, modifier = Modifier.semantics { contentDescription = "Olvidar $name" }) { Text("Olvidar PC") }
    if (asking) androidx.compose.material3.AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("¿Olvidar $name?") },
        text = { Text("Para volver a conectar este teléfono tendrás que escanear un QR nuevo.") },
        confirmButton = { Button(onClick = { asking = false; onForget() }) { Text("Olvidar") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun StreamingScreen(
    session: SessionState, message: String, sessionId: Long, facing: CameraFacing,
    model: FaroLinkViewModel, onStop: () -> Unit, modifier: Modifier = Modifier,
    capturedFps: Double = 0.0, encodedFps: Double = 0.0,
    profiles: List<VideoProfile> = emptyList(), selectedProfile: VideoProfile = VideoProfile.DEFAULT,
    profilePending: Boolean = false, profileStatus: String = "", sentFps: Double = 0.0,
) {
    val state by model.uiState.collectAsState()
    HoldOrientation(turningWouldEndRecording(state.recordingPhase, facing, selectedProfile.fps))
    val context = LocalContext.current
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) model.chooseAudio(AudioMode.PHONE) else model.microphoneDenied() }
    val recording = RecordingControls(state.recordingPhase, state.recordingMillis, state.recordingMessage, state.recordingSupported,
        onStart = { model.startRecording() }, onStop = { model.stopRecording() },
        mode = state.audioMode, devices = state.audioDevices, pcDevice = state.pcAudio, audio = state.recordingAudio,
        onChooseAudio = { mode, device ->
            if (mode != AudioMode.PHONE || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.chooseAudio(mode, device)
            else microphone.launch(Manifest.permission.RECORD_AUDIO)
        },
        onRefreshDevices = model::refreshAudioDevices, onMute = model::setMuted)
    val quality = QualityControls(profiles, selectedProfile, profilePending, profileStatus, model::selectProfile, model::refreshProfiles,
        state.zoomRatio, state.zoomMin, state.zoomMax, model::setZoom, capturedFps, encodedFps, sentFps)
    LiveScreen(session == SessionState.TRANSMITTING, message, facing,
        onChangeCamera = { model.setFacing(if (facing == CameraFacing.BACK) CameraFacing.FRONT else CameraFacing.BACK) },
        onStop = onStop, modifier = modifier, recording = recording, quality = quality) { place -> StreamingCamera(model, facing, sessionId, place, selectedProfile) }
}

@Composable
private fun ActionIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
}

@Composable
internal fun ProfilePicker(profiles: List<VideoProfile>, selected: VideoProfile, pending: Boolean, status: String, onSelect: (VideoProfile) -> Unit, onRefresh: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) onRefresh() }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = profiles.isNotEmpty() && !pending, modifier = Modifier.fillMaxWidth()) {
            Text("${selected.width} × ${selected.height} · ${selected.fps} fps ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            profiles.forEach { profile ->
                DropdownMenuItem(text = { Text("${profile.width} × ${profile.height} · ${profile.fps} fps${if (profile.fps == 60) " (experimental)" else ""}") }, onClick = { expanded = false; onSelect(profile) })
            }
        }
    }
    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
    if (profiles.isEmpty()) TextButton(onClick = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) onRefresh()
        else permission.launch(Manifest.permission.CAMERA)
    }) { Text("Consultar perfiles") }
}

@Composable
internal fun ConnectionModeScreen(compatibility: UvcCompatibility, onSecure: () -> Unit, onUvc: () -> Unit, onCancel: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val horizontal = maxWidth > maxHeight && maxWidth >= 480.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Elige cómo conectar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (horizontal) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecureModeCard(onSecure, Modifier.weight(1f))
                    UvcModeCard(compatibility, onUvc, Modifier.weight(1f))
                }
            } else {
                SecureModeCard(onSecure, Modifier.fillMaxWidth())
                UvcModeCard(compatibility, onUvc, Modifier.fillMaxWidth())
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
        }
    }
}

@Composable
private fun SecureModeCard(onSecure: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Modo seguro FaroLink", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("QR, USB y aprobación en la PC.", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onSecure, modifier = Modifier.fillMaxWidth()) { Text("Usar modo seguro") }
        }
    }
}

@Composable
private fun UvcModeCard(compatibility: UvcCompatibility, onUvc: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Webcam UVC", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(if (compatibility is UvcCompatibility.Available) "Usa Webcam del sistema Android." else "Requiere Android 14 y soporte del fabricante.", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onUvc, enabled = compatibility is UvcCompatibility.Available, modifier = Modifier.fillMaxWidth()) { Text("Usar webcam UVC") }
        }
    }
}

@Composable
private fun UvcNoticeScreen(onConfirm: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Antes de continuar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Text("Windows expondrá una webcam estándar. FaroLink no controla qué otra app puede abrirla.", modifier = Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onErrorContainer)
        }
        Text("Usa este modo solo si aceptas que Zoom, Discord u otras aplicaciones puedan seleccionar la cámara mientras el modo Webcam esté activo.")
        Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth()) { Text("Entiendo, continuar") }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Volver al modo seguro") }
    }
}

@Composable
private fun UvcGuideScreen(compatibility: UvcCompatibility, onOpenSettings: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Activar webcam USB", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        if (compatibility is UvcCompatibility.Available) {
            Text("1. Conecta un cable USB‑C de datos a la PC.\n2. Abre Ajustes y busca Preferencias USB.\n3. Selecciona Webcam.\n4. Regresa a FaroLink Desktop y busca la cámara.")
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Abrir ajustes del sistema") }
        } else {
            Text("Este Android no cumple la versión mínima para la guía UVC. Usa el modo seguro FaroLink.")
        }
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Cerrar") }
    }
}

@Composable
private fun StatusCard(session: SessionState, message: String, fingerprint: String?) {
    val active = session == SessionState.TRANSMITTING
    val container = if (active) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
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
    var name by rememberSaveable { mutableStateOf(state.deviceName) }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ajustes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Cámara", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = state.cameraFacing == CameraFacing.BACK, onClick = { onFacing(CameraFacing.BACK) }, label = { Text("Trasera") })
            FilterChip(selected = state.cameraFacing == CameraFacing.FRONT, onClick = { onFacing(CameraFacing.FRONT) }, label = { Text("Frontal") })
        }
        ListItem(headlineContent = { Text("Resolución") }, supportingContent = { Text("${state.selectedProfile.width} × ${state.selectedProfile.height} · ${state.selectedProfile.fps} fps. Se cambia en la pantalla principal.") })
        HorizontalDivider()
        Text("Privacidad", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        ListItem(headlineContent = { Text("Micrófono") }, supportingContent = { Text("Solo se usa al grabar en el teléfono, si lo eliges como fuente de audio.") })
        ListItem(headlineContent = { Text("PC vinculadas") }, supportingContent = { Text(if (state.linkedPcs.isEmpty()) "Ninguna." else "${state.linkedPcs.joinToString { it.name }}. Se administran en la pantalla principal.") })
        HorizontalDivider()
        OutlinedTextField(value = name, onValueChange = { name = it.take(48) }, label = { Text("Nombre del teléfono") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onDeviceName(name); onClose() }, modifier = Modifier.fillMaxWidth()) { Text("Guardar y volver") }
    }
}

/** True only while the camera image fills the screen, without another page over it. */
internal val com.farolink.app.AndroidUiState.cameraScreenVisible: Boolean
    get() = SessionReducer.mayOpenCamera(session) && !modePickerVisible && !uvcNoticeVisible && !uvcGuideVisible && !scannerVisible && !settingsVisible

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
