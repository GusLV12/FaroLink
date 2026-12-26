package com.farolink.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.farolink.desktop.usb.NativePictureDialog
import com.farolink.protocol.SessionState

/** What the blur switch says. Without a session nothing is being blurred, whatever the last image was. */
/** While faces are looked for, a person appears only once theirs was seen. Without this hint it would look like a failure. */
private fun runningDetail(state: DesktopUiState): String =
    if (state.faces.enabled && state.faces.faces == 0) "${state.backgroundStatus} Si no apareces, mira a la cámara: con los rostros activos solo se muestra a quien tenga la cara a la vista o la haya mostrado antes." else state.backgroundStatus
internal fun blurDetail(state: DesktopUiState): String = when {
    !state.backgroundBlur -> "Oculta el lugar en la cámara FaroLink. Los vídeos grabados en el teléfono conservan el fondo real."
    state.session != SessionState.TRANSMITTING -> DesktopViewModel.BLUR_WAITING
    else -> runningDetail(state)
}

internal fun imageDetail(state: DesktopUiState): String = when {
    state.pictureBusy -> "Preparando la imagen…"
    state.pictureProblem.isNotEmpty() -> state.pictureProblem
    state.backgroundPicture == null -> "Pon una foto tuya en lugar del sitio donde estás. FaroLink guarda una copia en esta PC."
    !state.backgroundImage -> "Usa la imagen elegida en lugar del sitio donde estás."
    state.session != SessionState.TRANSMITTING -> DesktopViewModel.IMAGE_WAITING
    else -> runningDetail(state)
}

internal fun facesDetail(faces: FaceUiState): String = when {
    !faces.enabled -> "Cuenta a las personas y reconoce a quienes aceptaron registrarse. Se guarda cifrado en esta PC, sin fotos. Puede equivocarse: no lo uses como control de seguridad."
    else -> facesSummary(faces).ifEmpty { "Empezará a contar cuando llegue la imagen." }
}

/** The switches that change what other applications see. They stay in the same place with and without a session. */
@Composable
internal fun ControlsPane(state: DesktopUiState, model: DesktopViewModel) {
    val pick = { model.chooseBackgroundPicture(NativePictureDialog::pick) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text("Cámara y efectos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            SwitchRow("Cámara virtual", state.virtualCameraStatus, state.virtualCameraEnabled, enabled = !state.virtualCameraBusy) { if (it) model.enableVirtualCamera() else model.disableVirtualCamera() }
            HorizontalDivider()
            SwitchRow("Desenfocar fondo", blurDetail(state), state.backgroundBlur, onChange = model::setBackgroundBlur)
            HorizontalDivider()
            SwitchRow("Fondo con imagen", imageDetail(state), state.backgroundImage, enabled = !state.pictureBusy) { if (it && state.backgroundPicture == null) pick() else model.setBackgroundImage(it) }
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                state.backgroundPicture?.let { picture ->
                    Image(remember(picture) { picture.image.toComposeImageBitmap() }, contentDescription = "Imagen de fondo elegida", contentScale = ContentScale.Crop, modifier = Modifier.size(80.dp, 45.dp).clip(MaterialTheme.shapes.small))
                }
                OutlinedButton(onClick = pick, enabled = !state.pictureBusy) { Text(if (state.backgroundPicture == null) "Elegir imagen" else "Cambiar imagen") }
            }
            HorizontalDivider()
            SwitchRow("Detectar rostros", facesDetail(state.faces), state.faces.enabled, onChange = model::setFaceDetection)
        }
    }
}

/** The whole row is one switch, so its name, its state and its explanation are read together. */
@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
