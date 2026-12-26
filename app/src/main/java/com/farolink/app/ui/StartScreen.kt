package com.farolink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.farolink.app.CameraFacing
import com.farolink.app.LinkedPc
import com.farolink.app.LinkedPcs
import com.farolink.app.R
import com.farolink.protocol.SessionState

internal class StartActions(
    val onReconnect: (String) -> Unit, val onRename: (String, String) -> Unit, val onForget: (String) -> Unit,
    val onLink: () -> Unit, val onCancel: () -> Unit, val onFacing: (CameraFacing) -> Unit,
    /** Null until something has been recorded. */
    val onOpenRecording: (() -> Unit)? = null,
)

/** No attempt is running, so a new one may start. */
internal fun SessionState.isIdle() = this == SessionState.UNPAIRED || this == SessionState.DISCONNECTED || this == SessionState.REJECTED || this == SessionState.FAILED

/** While connecting it names the PC, because with several linked the wrong one may have been chosen. */
internal fun startTitle(session: SessionState, pc: String?): String = when {
    session == SessionState.FAILED || session == SessionState.REJECTED -> session.label()
    session.isIdle() -> "Cámara apagada"
    pc != null -> "Conectando con $pc"
    else -> session.label()
}

/** Everything shown while the camera is off. [quality] is the profile picker, which needs a permission of its own. */
@Composable
internal fun StartScreen(
    session: SessionState, message: String, fingerprint: String?, linkedPcs: List<LinkedPc>, facing: CameraFacing,
    actions: StartActions, modifier: Modifier = Modifier, quality: @Composable () -> Unit,
) {
    val overview: @Composable () -> Unit = { Overview(session, message, fingerprint, linkedPcs) }
    val controls: @Composable () -> Unit = { Controls(session, linkedPcs, facing, actions, quality) }
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        if (maxWidth > maxHeight && maxWidth >= 480.dp) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) { overview() }
            Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { controls() }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { overview(); controls() }
    }
}

@Composable
private fun Overview(session: SessionState, message: String, fingerprint: String?, linkedPcs: List<LinkedPc>) {
    val problem = session == SessionState.FAILED || session == SessionState.REJECTED
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), color = if (problem) colors.errorContainer else colors.primaryContainer, contentColor = if (problem) colors.onErrorContainer else colors.onPrimaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_lens), contentDescription = null, modifier = Modifier.size(64.dp))
            Text(startTitle(session, linkedPcs.firstOrNull { it.pin == fingerprint }?.name), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center)
            Text("La cámara solo se enciende si la PC lo permite. Todo viaja por el cable USB, sin red.", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(session: SessionState, linkedPcs: List<LinkedPc>, facing: CameraFacing, actions: StartActions, quality: @Composable () -> Unit) {
    val idle = session.isIdle()
    if (!idle) OutlinedButton(onClick = actions.onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { ActionIcon(R.drawable.ic_action_stop); Text("Cancelar conexión") }
    if (linkedPcs.isEmpty()) Button(onClick = actions.onLink, enabled = idle, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { ActionIcon(R.drawable.ic_action_usb); Text("Vincular una PC") }
    else {
        LinkedPcList(linkedPcs, actions.onReconnect, actions.onRename, actions.onForget, enabled = idle)
        OutlinedButton(onClick = actions.onLink, enabled = idle, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { ActionIcon(R.drawable.ic_action_usb); Text("Vincular otra PC") }
    }
    actions.onOpenRecording?.let { open -> OutlinedButton(onClick = open, enabled = idle, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Abrir última grabación") } }
    Text("Imagen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = facing == CameraFacing.BACK, onClick = { actions.onFacing(CameraFacing.BACK) }, label = { Text("Cámara trasera") })
        FilterChip(selected = facing == CameraFacing.FRONT, onClick = { actions.onFacing(CameraFacing.FRONT) }, label = { Text("Cámara frontal") })
    }
    quality()
}

/** The fingerprint is shown because the name is only a label that the user can change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkedPcList(pcs: List<LinkedPc>, onReconnect: (String) -> Unit, onRename: (String, String) -> Unit, onForget: (String) -> Unit, enabled: Boolean = true) {
    Text(if (pcs.size == 1) "PC vinculada" else "PC vinculadas (${pcs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (pcs.size > 1) Text("Elige la que tiene el cable.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    pcs.forEach { pc ->
        key(pc.pin) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(pc.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Huella: ${pc.pin.chunked(4).take(3).joinToString(" ")}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { onReconnect(pc.pin) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        ActionIcon(R.drawable.ic_action_reconnect); Text(if (pcs.size == 1) "Reconectar con PC vinculada" else "Reconectar con ${pc.name}", textAlign = TextAlign.Center)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RenamePcButton(pc.name) { onRename(pc.pin, it) }
                        ForgetPcButton(pc.name) { onForget(pc.pin) }
                    }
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
    if (editing) AlertDialog(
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
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("¿Olvidar $name?") },
        text = { Text("Para volver a conectar este teléfono tendrás que escanear un QR nuevo.") },
        confirmButton = { Button(onClick = { asking = false; onForget() }) { Text("Olvidar") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancelar") } },
    )
}

internal fun SessionState.label(): String = when (this) {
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
