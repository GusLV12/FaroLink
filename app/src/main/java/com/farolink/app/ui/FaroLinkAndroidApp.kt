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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.annotation.DrawableRes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farolink.app.CameraFacing
import com.farolink.app.R
import com.farolink.app.AudioMode
import com.farolink.app.FaroLinkViewModel
import com.farolink.app.LinkedPc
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
                    title = { Text("FaroLink", fontWeight = FontWeight.SemiBold) },
                    actions = { TextButton(onClick = { viewModel.showSettings(true) }) { ActionIcon(R.drawable.ic_action_settings); Text("Ajustes") } },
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
                else -> HomeScreen(state.session, state.message, state.fingerprint, state.linkedPcs, state.sessionId, state.cameraFacing, viewModel, onConnect = { viewModel.showModePicker(true) }, onStop = viewModel::stop, capturedFps = state.capturedFps, encodedFps = state.encodedFps, profiles = state.profiles, selectedProfile = state.selectedProfile, profilePending = state.profilePending, profileStatus = state.profileStatus, sentFps = state.sentFps, lastRecording = state.lastRecording)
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
    profilePending: Boolean = false, profileStatus: String = "", lastRecording: android.net.Uri? = null,
) {
    val context = LocalContext.current
    if (SessionReducer.mayOpenCamera(session)) {
        StreamingScreen(session, message, sessionId, facing, model, onStop, modifier, capturedFps, encodedFps, profiles, selectedProfile, profilePending, profileStatus, sentFps)
        return
    }
    StartScreen(session, message, fingerprint, linkedPcs, facing,
        StartActions(model::reconnect, model::renamePc, model::forgetPc, onConnect, onStop, model::setFacing,
            lastRecording?.let { { openRecording(context, it) } }), modifier) {
        ProfilePicker(profiles, selectedProfile, profilePending, profileStatus, model::selectProfile, model::refreshProfiles)
    }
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
    KeepScreenOn()
    RecordingTap(state.recordingPhase)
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

/** Only offered with the camera off, because leaving the app ends the session. */
private fun openRecording(context: android.content.Context, video: android.net.Uri) {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(view) }
        .onFailure { android.widget.Toast.makeText(context, "No se pudo abrir. Búscala en Películas/FaroLink.", android.widget.Toast.LENGTH_LONG).show() }
}

@Composable
internal fun ActionIcon(@DrawableRes icon: Int) {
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
        Text("FaroLink ${com.farolink.protocol.BuildInfo.VERSION} · ${com.farolink.protocol.BuildInfo.ID}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** True only while the camera image fills the screen, without another page over it. */
internal val com.farolink.app.AndroidUiState.cameraScreenVisible: Boolean
    get() = SessionReducer.mayOpenCamera(session) && !modePickerVisible && !uvcNoticeVisible && !uvcGuideVisible && !scannerVisible && !settingsVisible
