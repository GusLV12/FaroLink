package com.farolink.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
private val HOUR = DateTimeFormatter.ofPattern("HH:mm:ss")
private fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

internal fun visitTime(visit: FaceVisitRow): String {
    val start = local(visit.entered); val end = local(visit.seen)
    return DAY.format(start) + if (visit.present) " · sigue presente" else " – " + (if (start.toLocalDate() == end.toLocalDate()) HOUR else DAY).format(end)
}

/** Says who is in the image without claiming more than what was recognized. */
internal fun facesSummary(faces: FaceUiState): String {
    val count = faces.faces ?: return ""
    val total = when (count) { 0 -> "Ningún rostro en la imagen"; 1 -> "1 rostro en la imagen"; else -> "$count rostros en la imagen" }
    if (faces.people.isEmpty()) return "$total."
    val unknown = (count - faces.present.size).coerceAtLeast(0)
    val who = faces.present + when (unknown) { 0 -> emptyList(); 1 -> listOf("1 desconocido"); else -> listOf("$unknown desconocidos") }
    return if (who.isEmpty()) "$total." else "$total: ${who.joinToString(", ")}."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FacesPane(faces: FaceUiState, transmitting: Boolean, model: DesktopViewModel) {
    var registering by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<FacePersonRow?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Rostros", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (faces.enabled) Text(if (faces.people.isEmpty()) "● Detección de rostros activa" else "● Reconocimiento de rostros activo", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            else Text("Cuenta las personas frente al teléfono y reconoce a quienes hayan aceptado registrarse. Todo se procesa y se guarda cifrado en esta PC, sin fotos. Puede equivocarse: no lo uses como control de seguridad.", style = MaterialTheme.typography.bodySmall)
            if (faces.enabled) facesSummary(faces).let { if (it.isNotEmpty()) Text(it) }
            if (faces.status.isNotEmpty()) Text(faces.status, style = MaterialTheme.typography.bodySmall)
            if (faces.notice.isNotEmpty()) Text(faces.notice, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { model.setFaceDetection(!faces.enabled) }) { Text(if (faces.enabled) "Dejar de detectar" else "Detectar rostros") }
                if (faces.enrolling.isNotEmpty()) OutlinedButton(onClick = model::cancelFaceEnrollment) { Text("Cancelar registro") }
                else if (faces.enabled) OutlinedButton(onClick = { registering = true }, enabled = transmitting && !faces.unreadable) { Text("Registrar persona") }
                if (faces.visits.isNotEmpty()) TextButton(onClick = { history = !history }) { Text(if (history) "Ocultar historial" else "Ver historial") }
                if (faces.people.isNotEmpty() || faces.unreadable) TextButton(onClick = { erasing = true }) { Text("Borrar todos los datos de rostros") }
            }
            if (faces.people.isNotEmpty()) {
                HorizontalDivider()
                Text("Personas registradas", fontWeight = FontWeight.SemiBold)
                faces.people.forEach { person ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(person.name)
                            Text("Aceptó el ${DAY.format(local(person.since))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { removing = person }, modifier = Modifier.semantics { contentDescription = "Borrar a ${person.name}" }) { Text("Borrar") }
                    }
                }
            }
            if (history && faces.visits.isNotEmpty()) {
                HorizontalDivider()
                Text("Historial", fontWeight = FontWeight.SemiBold)
                Text("Las 100 visitas más recientes. Cada una se borra sola a los 30 días, o al abrir FaroLink si estaba cerrado.", style = MaterialTheme.typography.bodySmall)
                faces.visits.forEach { Text("${it.name} · ${visitTime(it)}", style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { clearing = true }) { Text("Borrar historial") }
            }
        }
    }
    if (registering) RegisterDialog(onCancel = { registering = false }) { registering = false; model.enrollFace(it) }
    removing?.let { person ->
        Confirm("¿Borrar a ${person.name}?", "Se borran la descripción de su cara y todo su historial. No se puede deshacer.", "Borrar persona", { removing = null }) { model.removeFace(person.id) }
    }
    if (clearing) Confirm("¿Borrar el historial?", "Se borran todas las visitas. Las personas siguen registradas. No se puede deshacer.", "Borrar visitas", { clearing = false }, model::forgetFaceVisits)
    if (erasing) Confirm("¿Borrar todos los datos de rostros?", "Se borran todas las personas registradas y su historial. No se puede deshacer.", "Borrar todo", { erasing = false }, model::eraseFaces)
}

@Composable
private fun RegisterDialog(onCancel: () -> Unit, onRegister: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var agreed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Registrar a una persona") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("FaroLink guardará una descripción de su cara en números, su nombre y las horas en que aparezca durante 30 días. Son datos biométricos: quedan cifrados en esta PC y puedes borrarlos cuando lo pida.")
                OutlinedTextField(value = name, onValueChange = { name = it.take(FaceWatch.MAX_NAME) }, label = { Text("Nombre") }, singleLine = true)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(agreed, role = Role.Checkbox) { agreed = it }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(agreed, onCheckedChange = null)
                    Text("Esta persona está aquí, sabe lo que se guarda y lo acepta. Si es menor de edad, lo acepta quien la tiene a su cargo.")
                }
                Text("Debe mirar a la cámara del teléfono, sola en la imagen, durante unos segundos.")
            }
        },
        confirmButton = { Button(onClick = { onRegister(name) }, enabled = agreed && name.isNotBlank()) { Text("Registrar") } },
        dismissButton = { OutlinedButton(onClick = onCancel) { Text("Cancelar") } },
    )
}

@Composable
private fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { Button(onClick = { onClose(); onConfirm() }) { Text(action) } },
    dismissButton = { OutlinedButton(onClick = onClose) { Text("Cancelar") } },
)
