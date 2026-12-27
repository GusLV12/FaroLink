package com.farolink.desktop

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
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
    val unknown = (count - faces.visible.size).coerceAtLeast(0)
    val who = faces.visible + when (unknown) { 0 -> emptyList(); 1 -> listOf("1 desconocido"); else -> listOf("$unknown desconocidos") }
    return if (who.isEmpty()) "$total." else "$total: ${who.joinToString(", ")}."
}

/** Frames each face of the preview and says who it is. It is drawn over the image, so it never reaches the virtual camera. */
@Composable
internal fun FaceMarks(marks: List<FaceMark>) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    marks.forEachIndexed { place, mark ->
        key(place) {
            val left by animateFloatAsState(mark.left, FOLLOW); val top by animateFloatAsState(mark.top, FOLLOW)
            val width by animateFloatAsState(mark.width, FOLLOW); val height by animateFloatAsState(mark.height, FOLLOW)
            val known = !mark.name.isNullOrEmpty()
            val line = if (known) Color(0xFF7BE0B0) else Color.White
            val shape = RoundedCornerShape(12.dp)
            Box(Modifier.offset(maxWidth * left, maxHeight * top).size(maxWidth * width, maxHeight * height).testTag("face")
                // The dark line inside keeps the frame visible over a white wall.
                .border(2.dp, line, shape).border(4.dp, Color.Black.copy(alpha = .35f), shape))
            if (mark.name != null) Text(mark.name.ifEmpty { "Desconocido" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = if (known) Color(0xFF07281A) else Color.White,
                // Under the face, or inside its frame when there is no room left below.
                modifier = Modifier.offset(maxWidth * left.coerceIn(0f, 1f), min(maxHeight * (top + height) + 6.dp, maxHeight - 28.dp)).widthIn(max = 180.dp)
                    .background(if (known) line else Color.Black.copy(alpha = .65f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
        }
    }
}

private val FOLLOW = tween<Float>(140, easing = LinearEasing)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FacesPane(faces: FaceUiState, transmitting: Boolean, model: DesktopViewModel) {
    var registering by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<FacePersonRow?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<FaceCaptureRow?>(null) }
    var emptying by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    // Turned off and with nothing stored, the switch in ControlsPane already says all there is to say.
    if (faces.enabled || faces.people.isNotEmpty() || faces.visits.isNotEmpty() || faces.captures.isNotEmpty() || faces.unreadable || faces.status.isNotEmpty() || faces.notice.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Personas", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (faces.enabled) Text(if (faces.people.isEmpty()) "● Detección de rostros activa" else "● Reconocimiento de rostros activo", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            if (faces.enabled) Text("Los recuadros solo se ven en esta ventana, no en la videollamada.", style = MaterialTheme.typography.bodySmall)
            // Once someone has been counted, the switch says how many; "searching" next to it would contradict it.
            if (faces.status.isNotEmpty() && !(faces.faces != null && faces.status == FaceWatch.ACTIVE)) Text(faces.status, style = MaterialTheme.typography.bodySmall)
            if (faces.notice.isNotEmpty()) Text(faces.notice, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (faces.enrolling.isNotEmpty()) OutlinedButton(onClick = model::cancelFaceEnrollment) { Text("Cancelar registro") }
                else if (faces.enabled) OutlinedButton(onClick = { registering = true }, enabled = transmitting && !faces.unreadable) { Text("Registrar persona") }
                if (faces.visits.isNotEmpty()) TextButton(onClick = { history = !history }) { Text(if (history) "Ocultar historial" else "Ver historial") }
                if (faces.people.isNotEmpty() || faces.captures.isNotEmpty() || faces.unreadable) TextButton(onClick = { erasing = true }) { Text("Borrar todos los datos de rostros") }
            }
            if (faces.enabled) {
                HorizontalDivider()
                SwitchRow("Capturar rostros nuevos", if (faces.capturing) "● Se guarda una foto de cada rostro sin registrar. Avisa a quienes estén delante de la cámara."
                    else "Guarda una foto del rostro de quien no esté registrado. Quedan cifradas en esta PC y se borran a los 30 días.", faces.capturing, onChange = model::setFaceCaptures)
            }
            if (faces.captures.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { shown = !shown }) { Text(if (shown) "Ocultar capturas" else "Ver capturas (${faces.captures.size})") }
                    if (shown) TextButton(onClick = { emptying = true }) { Text("Borrar capturas") }
                }
                if (shown) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    faces.captures.forEach { capture -> key(capture.id) { CaptureCard(capture, faces.enabled && !faces.unreadable, { naming = capture }) { model.deleteFaceCapture(capture.id) } } }
                }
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
    naming?.let { capture -> RegisterDialog(live = false, onCancel = { naming = null }) { naming = null; model.nameFaceCapture(capture.id, it) } }
    if (emptying) Confirm("¿Borrar las capturas?", "Se borran las fotos de los rostros nuevos. No se puede deshacer.", "Borrar fotos", { emptying = false }, model::deleteFaceCaptures)
    removing?.let { person ->
        Confirm("¿Borrar a ${person.name}?", "Se borran la descripción de su cara y todo su historial. No se puede deshacer.", "Borrar persona", { removing = null }) { model.removeFace(person.id) }
    }
    if (clearing) Confirm("¿Borrar el historial?", "Se borran todas las visitas. Las personas siguen registradas. No se puede deshacer.", "Borrar visitas", { clearing = false }, model::forgetFaceVisits)
    if (erasing) Confirm("¿Borrar todos los datos de rostros?", "Se borran todas las personas registradas, su historial y las capturas. No se puede deshacer.", "Borrar todo", { erasing = false }, model::eraseFaces)
}

@Composable
private fun CaptureCard(capture: FaceCaptureRow, canName: Boolean, onName: () -> Unit, onDelete: () -> Unit) = Column(Modifier.widthIn(max = 150.dp)) {
    val picture = remember(capture.id) { runCatching { org.jetbrains.skia.Image.makeFromEncoded(capture.jpeg).toComposeImageBitmap() }.getOrNull() }
    val time = DAY.format(local(capture.taken))
    if (picture != null) Image(picture, contentDescription = "Rostro capturado el $time", modifier = Modifier.size(120.dp).clip(MaterialTheme.shapes.small))
    else Text("No se pudo leer esta foto.", style = MaterialTheme.typography.bodySmall)
    Text(time, style = MaterialTheme.typography.bodySmall)
    if (canName && capture.nameable) TextButton(onClick = onName, modifier = Modifier.semantics { contentDescription = "Poner nombre al rostro del $time" }) { Text("Poner nombre") }
    TextButton(onClick = onDelete, modifier = Modifier.semantics { contentDescription = "Borrar la captura del $time" }) { Text("Borrar") }
}

@Composable
private fun RegisterDialog(live: Boolean = true, onCancel: () -> Unit, onRegister: (String) -> Unit) {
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
                Text(if (live) "Debe mirar a la cámara, sola en la imagen, durante unos segundos." else "Se usará la cara de la captura, y la foto se borrará.")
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
