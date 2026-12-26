package com.farolink.app

import androidx.camera.video.AudioStats
import androidx.camera.video.VideoRecordEvent

/** Says only that recording goes well; the screen already shows it with the timer. */
internal const val RECORDING_MESSAGE = "Grabando en este teléfono."

enum class RecordingPhase { IDLE, STARTING, RECORDING, STOPPING }

internal fun formatDuration(millis: Long): String {
    val total = millis.coerceAtLeast(0) / 1000
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, hours, minutes, seconds)
    else "%02d:%02d".format(java.util.Locale.ROOT, minutes, seconds)
}

/** Maps CameraX `VideoRecordEvent.Finalize` error codes to a user message. */
internal fun recordingResultMessage(error: Int): String = when (error) {
    VideoRecordEvent.Finalize.ERROR_NONE -> "Grabación guardada en Películas/FaroLink."
    VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> "Se agotó el espacio de almacenamiento. Se conservó lo grabado hasta ese momento."
    VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> "La cámara dejó de enviar imagen. Se conservó lo grabado hasta ese momento."
    VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED -> "Se alcanzó el límite de duración. Se conservó la grabación."
    VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> "Se alcanzó el límite de tamaño. Se conservó la grabación."
    VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> "La grabación terminó antes de recibir imagen; no se guardó ningún archivo."
    VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS, VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED, VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR ->
        "No se pudo grabar el vídeo. Revisa el almacenamiento e inténtalo de nuevo."
    else -> "La grabación terminó con un error (código $error). Puede haberse guardado parcialmente."
}

/** Whether CameraX left a video that can be opened. */
internal fun recordingWasKept(error: Int): Boolean = error in setOf(
    VideoRecordEvent.Finalize.ERROR_NONE, VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE, VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
    VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED, VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
)

/** What the recording is doing with audio, derived from CameraX `AudioStats.audioState`. */
enum class RecordingAudio { OFF, ACTIVE, MUTED, UNAVAILABLE }

internal fun recordingAudioOf(audioState: Int): RecordingAudio = when (audioState) {
    AudioStats.AUDIO_STATE_ACTIVE -> RecordingAudio.ACTIVE
    AudioStats.AUDIO_STATE_MUTED -> RecordingAudio.MUTED
    AudioStats.AUDIO_STATE_DISABLED -> RecordingAudio.OFF
    else -> RecordingAudio.UNAVAILABLE
}

internal fun recordingAudioLabel(audio: RecordingAudio): String = when (audio) {
    RecordingAudio.OFF -> "Sin audio"
    RecordingAudio.ACTIVE -> "Micrófono activo"
    RecordingAudio.MUTED -> "Micrófono silenciado"
    RecordingAudio.UNAVAILABLE -> "El micrófono no está disponible; el vídeo continúa sin audio."
}

/** What remains after the 60 fps recorder closes its file. */
internal data class RecordingOutcome(val keep: Boolean, val message: String?)

/** A failure halfway must not discard a file that could still be closed correctly. */
internal fun recordingOutcome(failure: String?, hasVideo: Boolean, closeError: String?): RecordingOutcome = when {
    !hasVideo -> RecordingOutcome(false, failure ?: "No se grabó ningún fotograma.")
    closeError != null -> RecordingOutcome(false, failure ?: "No se pudo cerrar el archivo: $closeError")
    failure != null -> RecordingOutcome(true, "$failure Se conservó lo grabado hasta ese momento.")
    else -> RecordingOutcome(true, null)
}

/**
 * An MP4 with an audio track but no audio samples cannot be closed, which would lose the video. This keeps the last
 * sample recorded before the video began, to be written only when no other one arrived.
 */
internal class EmptyAudioGuard {
    private var written = false
    private var spare: ByteArray? = null
    fun skipped(sample: ByteArray) { if (!written) spare = sample }
    fun written() { written = true; spare = null }
    fun missingSample(): ByteArray? = if (written) null else spare
}

/** Longest credible time between capturing a frame and receiving it encoded. */
private const val MAX_ENCODER_DELAY_US = 500_000L
/**
 * Moment the first frame was captured, in the [System.nanoTime] clock that also dates the audio. Android stamps
 * camera frames sent to an encoder with that clock; using the arrival time instead would leave the audio early by
 * the encoder delay. A stamp from any other clock falls back to the arrival time.
 */
internal fun firstFrameTimeUs(presentationUs: Long, arrivalUs: Long): Long =
    if (arrivalUs - presentationUs in 0..MAX_ENCODER_DELAY_US) presentationUs else arrivalUs

/**
 * Time by which sound comes out of the AAC encoder later than its timestamps say. Android's own encoder adds 2048
 * samples and does not report them, so the caller subtracts this. Other encoders have not been measured.
 */
internal fun aacDelayUs(encoder: String, sampleRate: Int): Long =
    if (encoder == "c2.android.aac.encoder" || encoder == "OMX.google.aac.encoder") 2_048 * 1_000_000L / sampleRate else 0

/** Closing an MP4 needs space too, so recording ends before the storage is completely full. */
internal const val MIN_RECORDING_BYTES = 100L * 1024 * 1024
/** Unknown space (null) does not block a recording. */
internal fun hasRecordingSpace(freeBytes: Long?): Boolean = freeBytes == null || freeBytes >= MIN_RECORDING_BYTES

enum class AudioMode { NONE, PHONE, PC }
