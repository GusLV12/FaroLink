package com.farolink.app

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.farolink.app.usb.AndroidConnection
import com.farolink.protocol.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

enum class CameraFacing { FRONT, BACK }
data class AndroidUiState(
    val session: SessionState = SessionState.UNPAIRED, val message: String = "Sin conexión",
    val scannerVisible: Boolean = false, val modePickerVisible: Boolean = false,
    val uvcNoticeVisible: Boolean = false, val uvcGuideVisible: Boolean = false,
    val connectionMode: ConnectionMode? = null,
    val uvcCompatibility: UvcCompatibility = UvcCompatibilityPolicy.evaluate(Build.VERSION.SDK_INT),
    val settingsVisible: Boolean = false, val cameraFacing: CameraFacing = CameraFacing.BACK,
    val microphoneEnabled: Boolean = false, val deviceName: String = Build.MODEL,
    val fingerprint: String? = null, val confirmFingerprint: Boolean = false,
    val linkedPcs: List<LinkedPc> = emptyList(), val encodedFrames: Long = 0, val capturedFps: Double = 0.0, val encodedFps: Double = 0.0, val sentFps: Double = 0.0, val sessionId: Long = 0,
    val profiles: List<VideoProfile> = emptyList(), val selectedProfile: VideoProfile = VideoProfile.DEFAULT,
    val profilePending: Boolean = false, val profileStatus: String = "Consultando capacidades…",
    val zoomRatio: Float = 1f, val zoomMin: Float = 1f, val zoomMax: Float = 1f,
    val recordingPhase: RecordingPhase = RecordingPhase.IDLE, val recordingMillis: Long = 0, val recordingMessage: String = "",
    val recordingSupported: Boolean = false, val recordingAudio: RecordingAudio = RecordingAudio.OFF,
    /** The last video saved since the app was opened. */
    val lastRecording: android.net.Uri? = null,
    val audioMode: AudioMode = AudioMode.NONE, val pcAudio: AudioDevice? = null, val audioDevices: List<AudioDevice> = emptyList(),
)
/** A recording that never receives a frame is cancelled after this long. */
private const val START_TIMEOUT_MS = 6_000L

class FaroLinkViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("farolink-pairs", 0)
    private val state = MutableStateFlow(AndroidUiState(linkedPcs = loadPcs(), deviceName = preferences.getString("name", Build.MODEL) ?: Build.MODEL))
    val uiState: StateFlow<AndroidUiState> = state
    private fun loadPcs() = LinkedPcs.load(preferences.getString("pcs", null), preferences.getString("pc-pin", null), preferences.getString("pc-key", null))
    /** The single PC of older versions is removed in the same write that saves the list. */
    private fun savePcs(pcs: List<LinkedPc>): Boolean =
        preferences.edit().putString("pcs", LinkedPcs.encode(pcs)).remove("pc-pin").remove("pc-key").commit()
    private val connection = AndroidConnection(application)
    private val captureRate = FrameRateMeter()
    private val encodeRate = FrameRateMeter()
    private val sentRate = FrameRateMeter()
    private val sensorClock = SensorClock()
    private var lastWorkingProfile = VideoProfile.DEFAULT
    /** What the camera in use offers, before leaving out what the PC cannot receive. */
    private var cameraProfiles = emptyList<VideoProfile>()
    private var pcVideo: VideoSupport? = null
    private var fallbackProfile: VideoProfile? = null
    private var stableFallbackProfile: VideoProfile? = null
    private var pendingConfiguration: VideoConfiguration? = null
    private var captureReady = false
    private var lastCaptureArrival = 0L
    private var captureGeneration = 0L
    private var configurationGeneration = 0L
    private var facingRequest = 0L
    init {
        getApplication<Application>().cacheDir.listFiles { file -> file.name.startsWith("farolink-") }?.forEach { it.delete() }
        refreshProfiles()
        viewModelScope.launch {
            while (true) {
                delay(1_000)
                synchronized(this@FaroLinkViewModel) {
                    if (permitted) {
                        val now = System.nanoTime()
                        update { it.copy(capturedFps = captureRate.rate(now), encodedFps = encodeRate.rate(now), sentFps = sentRate.rate(now)) }
                        if (captureReady && state.value.selectedProfile.fps == 60 && lastCaptureArrival != 0L && now - lastCaptureArrival > 4_000_000_000L) {
                            captureReady = false
                            recoverProfile(state.value.selectedProfile, "La captura se interrumpió.")
                        }
                    }
                }
            }
        }
    }
    /**
     * One recorder for the whole session so a recording can continue when the camera is rebound. It asks for HD only:
     * with any alternative, even a fallback strategy, CameraX records 480p next to the preview and the stream even where 720p works.
     */
    private var recorder = newRecorder(QualitySelector.from(Quality.HD))
    private var lowQualityRecorder = false
    private fun newRecorder(quality: QualitySelector) = Recorder.Builder().setQualitySelector(quality).build()
    /**
     * A new VideoCapture for every camera, over the same recorder. Rebinding the previous one, as CameraX documents,
     * leaves the video frozen on its last frame when the preview and the recording share a camera stream.
     */
    fun newVideoCapture(): VideoCapture<Recorder> = VideoCapture.withOutput(recorder)
    /** For a camera that cannot record HD next to the stream. False when there is nothing lower or a recording is open. */
    @Synchronized fun lowerRecordingQuality(): Boolean {
        if (lowQualityRecorder || activeRecording != null) return false
        lowQualityRecorder = true
        recorder = newRecorder(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
        return true
    }
    private var activeRecording: Recording? = null
    private var recordingStopReason: String? = null
    /** The 60 fps route has no CameraX recorder: its encoder output is saved by [StreamRecorder] instead. */
    @Volatile private var streamRecorder: Any? = null
    @Volatile private var encoderMode = false
    @Volatile private var videoRotation = 0
    /** The encoder reports its format once, when it starts, so keep it for a recording that begins later. */
    @Volatile private var latestVideoFormat: android.media.MediaFormat? = null
    /** Set by the camera route so a recording can begin on a fresh key frame instead of waiting up to a second. */
    @Volatile var requestKeyFrame: (() -> Unit)? = null
    @Synchronized fun setRecordingSupported(supported: Boolean, encoder: Boolean = false) {
        val modeChanged = encoder != encoderMode
        encoderMode = encoder
        update { it.copy(recordingSupported = supported && Build.VERSION.SDK_INT >= 29) }
        if (!supported) latestVideoFormat = null
        if (!supported) stopRecording("Se detuvo la grabación: este modo de cámara no la admite.")
        else if (modeChanged) stopRecording("Se detuvo la grabación: cambió el modo de cámara.")
    }
    fun recordFormat(format: android.media.MediaFormat) { latestVideoFormat = format; if (Build.VERSION.SDK_INT >= 29) (streamRecorder as? StreamRecorder)?.onVideoFormat(format) }
    fun recordFrame(buffer: java.nio.ByteBuffer, info: android.media.MediaCodec.BufferInfo) { if (Build.VERSION.SDK_INT >= 29) (streamRecorder as? StreamRecorder)?.onVideoFrame(buffer, info) }
    private val clockSync = ClockSync()
    private var pcSession: PcAudioSession? = null
    private var audioCounter = 0L
    private class PcAudioSession(val generation: Long, val device: AudioDevice, val file: java.io.File) {
        val out = java.io.BufferedOutputStream(java.io.FileOutputStream(file), 64 * 1024)
        var timeline: AudioTimeline? = null
        val lead = PcAudioLead()
        /** True from the request until the video is asked to begin. */
        var waiting = true
        var lost = false
        var muted = false
        var failed = false
    }
    private fun nowUs() = System.nanoTime() / 1_000
    @Synchronized fun setMicrophone(enabled: Boolean) = chooseAudio(if (enabled) AudioMode.PHONE else AudioMode.NONE)
    @Synchronized fun chooseAudio(mode: AudioMode, device: AudioDevice? = null) {
        if (state.value.recordingPhase != RecordingPhase.IDLE) return
        if (mode == AudioMode.PC && (device == null || !permitted)) return
        update { it.copy(audioMode = mode, microphoneEnabled = mode == AudioMode.PHONE, pcAudio = if (mode == AudioMode.PC) device else null,
            recordingMessage = when (mode) {
                AudioMode.NONE -> ""
                AudioMode.PHONE -> "El audio se grabará con el micrófono del teléfono."
                AudioMode.PC -> "El audio se grabará con ${device?.name}. La PC solo lo captura mientras grabas."
            }) }
        if (mode == AudioMode.PC) measureClock()
    }
    @Synchronized fun microphoneDenied() = update { it.copy(audioMode = AudioMode.NONE, microphoneEnabled = false, recordingMessage = "Permiso de micrófono denegado. La grabación seguirá sin audio.") }
    @Synchronized fun refreshAudioDevices() { if (permitted) runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_DEVICES_REQUEST)) } }
    private fun measureClock() {
        clockSync.reset()
        viewModelScope.launch {
            repeat(5) {
                synchronized(this@FaroLinkViewModel) { if (permitted) runCatching { connection.send(ProtocolFrame(FrameType.CLOCK_PING, AudioMessages.encodePing(nowUs()))) } }
                delay(30)
            }
        }
    }
    @Synchronized fun setMuted(muted: Boolean) {
        if (state.value.recordingAudio != RecordingAudio.ACTIVE && state.value.recordingAudio != RecordingAudio.MUTED) return
        val pc = pcSession
        if (pc != null) pc.muted = muted
        else if (Build.VERSION.SDK_INT >= 29 && streamRecorder is StreamRecorder) (streamRecorder as StreamRecorder).muted = muted
        else (activeRecording ?: return).mute(muted)
        update { it.copy(recordingAudio = if (muted) RecordingAudio.MUTED else RecordingAudio.ACTIVE) }
    }
    @android.annotation.SuppressLint("MissingPermission")
    @androidx.annotation.OptIn(androidx.camera.video.ExperimentalPersistentRecording::class)
    @Synchronized fun startRecording() {
        val current = state.value
        if (activeRecording != null || streamRecorder != null || !current.recordingSupported || current.recordingPhase != RecordingPhase.IDLE) return
        val app = getApplication<Application>()
        val pcDevice = if (current.audioMode == AudioMode.PC) current.pcAudio else null
        if (current.audioMode == AudioMode.PC && (pcDevice == null || !permitted || clockSync.offsetUs == null)) {
            update { it.copy(recordingMessage = "La fuente de audio de la PC no está lista. Vuelve a elegirla o graba sin audio.") }
            return
        }
        if (!hasRecordingSpace(freeRecordingBytes())) {
            update { it.copy(recordingMessage = "No hay espacio suficiente para grabar. Libera al menos ${MIN_RECORDING_BYTES / (1024 * 1024)} MB.") }
            return
        }
        recordingStopReason = null
        if (pcDevice != null) { awaitPcAudio(PcAudioSession(++audioCounter, pcDevice, java.io.File(app.cacheDir, "farolink-pcm-${System.nanoTime()}.raw"))); return }
        beginRecording(null)
    }
    /** Asks for the sound first and starts the video when it arrives, so that the first words are not lost. */
    private fun awaitPcAudio(session: PcAudioSession) {
        pcSession = session
        update { it.copy(recordingPhase = RecordingPhase.STARTING, recordingMillis = 0, recordingAudio = RecordingAudio.ACTIVE, recordingMessage = "Preparando el audio de la PC…") }
        runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect(session.device.id, session.generation))) }
        viewModelScope.launch { delay(PC_AUDIO_WAIT_MS); beginWithPcAudio(session) }
    }
    @Synchronized private fun beginWithPcAudio(session: PcAudioSession) {
        if (pcSession !== session || !session.waiting) return
        if (!state.value.recordingSupported) { stopRecording("La cámara dejó de estar lista."); return }
        session.waiting = false
        beginRecording(session)
    }
    private fun cancelPcAudio(session: PcAudioSession) {
        pcSession = null
        runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect("", session.generation))) }
        runCatching { session.out.close() }
        session.file.delete()
    }
    private fun startTimeline(session: PcAudioSession, startUs: Long) {
        session.timeline = AudioTimeline(startUs)
        session.lead.drain().forEach(::onPcAudio)
    }
    @android.annotation.SuppressLint("MissingPermission")
    @androidx.annotation.OptIn(androidx.camera.video.ExperimentalPersistentRecording::class)
    private fun beginRecording(session: PcAudioSession?) {
        val current = state.value
        val app = getApplication<Application>()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "FaroLink_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(java.util.Date()))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FaroLink")
        }
        val options = MediaStoreOutputOptions.Builder(app.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build()
        val withAudio = current.audioMode == AudioMode.PHONE && ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        update { it.copy(recordingPhase = RecordingPhase.STARTING, recordingMillis = 0, recordingAudio = when {
                session?.lost == true -> RecordingAudio.UNAVAILABLE
                withAudio || session != null -> RecordingAudio.ACTIVE
                else -> RecordingAudio.OFF
            },
            recordingMessage = if (current.audioMode == AudioMode.PHONE && !withAudio) "Sin permiso de micrófono: se grabará sin audio." else "Iniciando grabación…") }
        if (encoderMode && Build.VERSION.SDK_INT >= 29) { startEncoderRecording(app, withAudio, session); return }
        activeRecording = try {
            val pending = recorder.prepareRecording(app, options).asPersistentRecording()
            (if (withAudio) pending.withAudioEnabled() else pending).start(ContextCompat.getMainExecutor(app), ::onRecordingEvent)
        } catch (e: Exception) {
            session?.let(::cancelPcAudio)
            update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = "No se pudo iniciar la grabación: ${e.message ?: "error desconocido"}") }
            null
        }
    }
    @androidx.annotation.RequiresApi(29)
    private fun startEncoderRecording(app: Application, withAudio: Boolean, session: PcAudioSession?) {
        val listener = object : StreamRecorder.Listener {
            override fun onStarted() = onEncoderStarted()
            override fun onFinished(uri: android.net.Uri?, message: String?) = onEncoderFinished(uri, message)
            override fun onAudioFailed(message: String) = onEncoderAudioFailed(message)
        }
        val recorder = StreamRecorder(app, videoRotation, withAudio, listener)
        try {
            recorder.open()
            streamRecorder = recorder
            latestVideoFormat?.let { recorder.onVideoFormat(it) }
            runCatching { requestKeyFrame?.invoke() }
            viewModelScope.launch {
                delay(START_TIMEOUT_MS)
                synchronized(this@FaroLinkViewModel) {
                    if (streamRecorder === recorder && state.value.recordingPhase == RecordingPhase.STARTING) stopRecording("La cámara no entregó imagen a tiempo.")
                }
            }
            if (recorder.audioNote.isNotEmpty()) update { it.copy(recordingAudio = RecordingAudio.OFF, recordingMessage = recorder.audioNote) }
        } catch (e: Exception) {
            session?.let(::cancelPcAudio)
            update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = "No se pudo iniciar la grabación: ${e.message ?: "error desconocido"}") }
        }
    }
    @androidx.annotation.RequiresApi(29)
    @Synchronized private fun onEncoderStarted() {
        val recorder = streamRecorder as? StreamRecorder ?: return
        // A stop requested while starting wins over a first frame that was already on its way.
        if (state.value.recordingPhase != RecordingPhase.STARTING) return
        val startedAt = android.os.SystemClock.elapsedRealtime()
        update { it.copy(recordingPhase = RecordingPhase.RECORDING, recordingMillis = 0, recordingMessage = recorder.audioNote.ifEmpty { RECORDING_MESSAGE }) }
        pcSession?.let { session ->
            startTimeline(session, recorder.anchorWallUs)
        }
        viewModelScope.launch {
            while (streamRecorder === recorder && state.value.recordingPhase == RecordingPhase.RECORDING) {
                update { it.copy(recordingMillis = android.os.SystemClock.elapsedRealtime() - startedAt) }
                val free = withContext(Dispatchers.IO) { freeRecordingBytes() }
                if (!hasRecordingSpace(free)) synchronized(this@FaroLinkViewModel) {
                    if (streamRecorder === recorder && state.value.recordingPhase == RecordingPhase.RECORDING) stopRecording("Se detuvo la grabación: queda poco espacio.")
                }
                delay(500)
            }
        }
    }
    /** Free space on the shared storage volume, or null when Android does not report it. */
    private fun freeRecordingBytes(): Long? =
        runCatching { getApplication<Application>().getExternalFilesDir(null)?.let { android.os.StatFs(it.path).availableBytes } }.getOrNull()
    @Synchronized private fun onEncoderAudioFailed(message: String) {
        if (state.value.recordingPhase in listOf(RecordingPhase.STARTING, RecordingPhase.RECORDING)) update { it.copy(recordingAudio = RecordingAudio.UNAVAILABLE, recordingMessage = message) }
    }
    @Synchronized private fun onEncoderFinished(uri: android.net.Uri?, message: String?) {
        streamRecorder = null
        if (uri != null) update { it.copy(lastRecording = uri) }
        val reason = recordingStopReason; recordingStopReason = null
        val result = message ?: "Grabación guardada en Películas/FaroLink."
        val base = if (reason != null) "$reason $result" else result
        val session = pcSession; pcSession = null
        if (session != null) finishPcAudio(session, uri ?: android.net.Uri.EMPTY, uri == null, base)
        else update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = base) }
    }
    @Synchronized fun stopRecording(reason: String? = null) {
        val encoder = streamRecorder
        if (encoder != null && Build.VERSION.SDK_INT >= 29) {
            recordingStopReason = reason
            pcSession?.let { runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect("", it.generation))) } }
            update { it.copy(recordingPhase = RecordingPhase.STOPPING, recordingMessage = "Guardando grabación…") }
            (encoder as StreamRecorder).stop()
            return
        }
        val waiting = pcSession?.takeIf { it.waiting }
        if (waiting != null) {
            cancelPcAudio(waiting)
            update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = listOfNotNull(reason, "Grabación cancelada antes de empezar.").joinToString(" ")) }
            return
        }
        val active = activeRecording ?: return
        recordingStopReason = reason
        pcSession?.let { runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect("", it.generation))) } }
        update { it.copy(recordingPhase = RecordingPhase.STOPPING, recordingMessage = "Guardando grabación…") }
        active.stop()
    }
    @Synchronized private fun onPcAudio(chunk: AudioChunk) {
        val session = pcSession ?: return
        if (chunk.generation != session.generation || session.failed) return
        val timeline = session.timeline
        if (timeline == null) {
            session.lead.add(chunk)
            if (session.waiting) viewModelScope.launch { beginWithPcAudio(session) }
            return
        }
        val phoneUs = clockSync.toPhoneUs(chunk.ptsUs) ?: return
        val pcm = if (session.muted) ByteArray(chunk.pcm.size) else chunk.pcm
        try { timeline.add(phoneUs, pcm) { bytes, offset, length -> session.out.write(bytes, offset, length) } }
        catch (_: java.io.IOException) {
            session.failed = true
            update { it.copy(recordingAudio = RecordingAudio.UNAVAILABLE, recordingMessage = "No se pudo guardar el audio de la PC; el vídeo continúa sin él.") }
        }
    }
    @Synchronized private fun onPcAudioLost(generation: Long) {
        val session = pcSession ?: return
        if (session.generation != generation) return
        session.lost = true
        update { it.copy(recordingAudio = RecordingAudio.UNAVAILABLE, recordingMessage = "Se perdió la fuente de audio de la PC. La grabación continúa en silencio; elige otra fuente al iniciar la siguiente.") }
        if (session.waiting) viewModelScope.launch { beginWithPcAudio(session) }
    }
    private fun finishPcAudio(session: PcAudioSession, uri: android.net.Uri, noValidData: Boolean, base: String) {
        // A recording can also end by itself, and the PC must not keep listening then.
        runCatching { connection.send(ProtocolFrame(FrameType.AUDIO_SELECT, AudioMessages.encodeSelect("", session.generation))) }
        val samples = session.timeline?.let { timeline ->
            runCatching { timeline.padTo(nowUs()) { bytes, offset, length -> session.out.write(bytes, offset, length) } }
            timeline.writtenSamples
        } ?: 0L
        runCatching { session.out.close() }
        if (session.failed || samples == 0L || uri == android.net.Uri.EMPTY || noValidData) {
            session.file.delete()
            update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = "$base No se agregó el audio de la PC.") }
            return
        }
        update { it.copy(recordingPhase = RecordingPhase.STOPPING, recordingMessage = "Agregando el audio de la PC…") }
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val outcome = runCatching { PcAudioMuxer.merge(app, uri, session.file, AUDIO_SAMPLE_RATE) }
            session.file.delete()
            synchronized(this@FaroLinkViewModel) {
                update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, lastRecording = outcome.getOrNull() ?: it.lastRecording, recordingMessage = outcome.fold(
                    { "$base Audio de la PC incluido." },
                    { "$base No se pudo agregar el audio de la PC (${it.message ?: "error"}); se conservó el vídeo sin audio." }
                )) }
            }
        }
    }
    @Synchronized private fun onRecordingEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Start -> {
                update { it.copy(recordingPhase = RecordingPhase.RECORDING, recordingMessage = RECORDING_MESSAGE) }
                pcSession?.let { startTimeline(it, nowUs()) }
            }
            is VideoRecordEvent.Status -> update {
                val reported = recordingAudioOf(event.recordingStats.audioStats.audioState)
                it.copy(recordingMillis = event.recordingStats.recordedDurationNanos / 1_000_000,
                    recordingAudio = if (it.recordingAudio == RecordingAudio.OFF || pcSession != null) it.recordingAudio else reported)
            }
            is VideoRecordEvent.Finalize -> {
                activeRecording = null
                val saved = event.outputResults.outputUri
                if (recordingWasKept(event.error) && saved != android.net.Uri.EMPTY) update { it.copy(lastRecording = saved) }
                val result = recordingResultMessage(event.error)
                val reason = recordingStopReason; recordingStopReason = null
                val base = if (reason != null && event.error == VideoRecordEvent.Finalize.ERROR_NONE) "$reason $result" else result
                val session = pcSession; pcSession = null
                if (session != null) finishPcAudio(session, event.outputResults.outputUri, event.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA, base)
                else update { it.copy(recordingPhase = RecordingPhase.IDLE, recordingAudio = RecordingAudio.OFF, recordingMessage = base) }
            }
            else -> Unit
        }
    }
    private var ticket: PairingTicket? = null
    private val attempt = AtomicLong()
    @Volatile private var permitted = false
    @Volatile var closeCapture: (() -> Unit)? = null
    @Synchronized private fun update(change: (AndroidUiState) -> AndroidUiState) { state.value = change(state.value) }
    fun showScanner(show: Boolean) = update { it.copy(scannerVisible = show) }
    fun showModePicker(show: Boolean) = update { it.copy(modePickerVisible = show) }
    fun chooseSecureMode() {
        stop()
        update { it.copy(session = SessionState.UNPAIRED, connectionMode = ConnectionMode.SECURE_FAROLINK, modePickerVisible = false, scannerVisible = true) }
    }
    fun chooseUvcMode() = update { it.copy(modePickerVisible = false, uvcNoticeVisible = true) }
    fun dismissUvcNotice() = update { it.copy(uvcNoticeVisible = false) }
    fun confirmUvcNotice() = update { it.copy(uvcNoticeVisible = false, uvcGuideVisible = true) }
    fun closeUvcGuide() = update { it.copy(uvcGuideVisible = false) }
    fun showSettings(show: Boolean) = update { it.copy(settingsVisible = show) }
    private fun recordingWouldSplit(targetFps: Int) =
        state.value.recordingPhase in listOf(RecordingPhase.STARTING, RecordingPhase.RECORDING) && !recordingSurvivesChange(encoderMode, targetFps)
    /** Reads what the other camera offers first, so that an unsupported quality does not end the session. */
    @Synchronized fun setFacing(facing: CameraFacing) {
        val request = ++facingRequest
        if (facing == state.value.cameraFacing) return
        viewModelScope.launch(Dispatchers.IO) {
            val offered = runCatching { CameraProfileDiscovery.candidates(getApplication(), facing) }.getOrDefault(emptyList())
            synchronized(this@FaroLinkViewModel) {
                if (request != facingRequest) return@synchronized
                val profiles = sharedProfiles(offered, pcVideo)
                val selected = state.value.selectedProfile
                val profile = profileForCamera(selected, profiles)
                if (recordingWouldSplit(profile.fps)) {
                    update { it.copy(recordingMessage = "Detén la grabación para cambiar de cámara: a 60 FPS no puede continuar en el mismo vídeo.") }
                    return@synchronized
                }
                cameraProfiles = offered
                val changed = profile != selected
                if (changed) { fallbackProfile = null; stableFallbackProfile = null }
                lastWorkingProfile = lastWorkingForCamera(lastWorkingProfile, profile, profiles)
                update { it.copy(cameraFacing = facing, zoomRatio = 1f, zoomMin = 1f, zoomMax = 1f, profiles = profiles, selectedProfile = profile,
                    recordingSupported = canRecordWhileChanging(it.recordingSupported, encoderMode),
                    profilePending = if (changed) permitted else it.profilePending,
                    profileStatus = when {
                        profiles.isEmpty() -> "Sin perfiles detectados; revisa el permiso de cámara."
                        changed -> "Esta cámara no ofrece la calidad anterior; se usará ${profile.width} × ${profile.height} a ${profile.fps} fps."
                        else -> "Perfiles detectados; la compatibilidad se confirma al iniciar."
                    }) }
            }
        }
    }
    fun setZoomRange(min: Float, max: Float) {
        if (!isValidZoomRange(min, max)) return
        update { it.copy(zoomMin = min, zoomMax = max, zoomRatio = clampZoom(it.zoomRatio, min, max) ?: min) }
    }
    fun setZoom(value: Float) {
        update { state -> clampZoom(value, state.zoomMin, state.zoomMax)?.let { state.copy(zoomRatio = it) } ?: state }
    }
    fun refreshProfiles() {
        val facing = state.value.cameraFacing
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { CameraProfileDiscovery.candidates(getApplication(), facing) }
            synchronized(this@FaroLinkViewModel) {
                if (state.value.cameraFacing != facing) return@synchronized
                cameraProfiles = result.getOrDefault(emptyList())
                val profiles = sharedProfiles(cameraProfiles, pcVideo)
                update { it.copy(profiles = profiles, profileStatus = if (profiles.isEmpty()) "Sin perfiles detectados; revisa el permiso de cámara." else "Perfiles detectados; la compatibilidad se confirma al iniciar.") }
            }
        }
    }
    @Synchronized fun selectProfile(profile: VideoProfile) {
        if (state.value.profilePending || profile !in state.value.profiles || profile == state.value.selectedProfile) return
        if (recordingWouldSplit(profile.fps)) {
            update { it.copy(recordingMessage = "Detén la grabación para cambiar a esta calidad: no puede continuar en el mismo vídeo.") }
            return
        }
        fallbackProfile = if (permitted) lastWorkingProfile else null
        stableFallbackProfile = null
        update { it.copy(selectedProfile = profile, recordingSupported = canRecordWhileChanging(it.recordingSupported, encoderMode), profilePending = permitted, profileStatus = if (permitted) "Aplicando calidad…" else "Calidad seleccionada; se confirmará al iniciar.") }
    }
    fun setDeviceName(name: String) { val value = name.trim().take(48).ifEmpty { Build.MODEL }; preferences.edit().putString("name", value).apply(); update { it.copy(deviceName = value) } }
    @Synchronized fun qrScanned(raw: String) {
        when (val result = PairingQr.decode(raw)) {
            is QrValidation.Invalid -> update { it.copy(message = "QR rechazado: ${result.reason}", scannerVisible = false, session = SessionState.FAILED) }
            is QrValidation.Valid -> {
                ticket = result.ticket
                update { it.copy(session = SessionState.QR_VALIDATED, message = "Compara esta huella con Windows.", scannerVisible = false, fingerprint = result.ticket.desktopFingerprint, confirmFingerprint = true) }
            }
        }
    }
    fun confirmFingerprint() {
        val candidate = ticket ?: return
        if (PairingQr.decode(PairingQr.encode(candidate)) !is QrValidation.Valid) { captureFailed("El QR venció. Genera otro."); return }
        update { it.copy(confirmFingerprint = false) }
        connect(candidate.desktopFingerprint, candidate)
    }
    /** Only the chosen PC can answer: the connection accepts no other fingerprint. */
    fun reconnect(pin: String) {
        if (state.value.linkedPcs.none { it.pin == pin }) return
        stop(); connect(pin, null)
    }
    @Synchronized fun renamePc(pin: String, name: String) {
        val pcs = LinkedPcs.rename(state.value.linkedPcs, pin, name)
        if (savePcs(pcs)) update { it.copy(linkedPcs = pcs) }
    }
    /** Ends the session only when it belongs to the PC being forgotten. */
    @Synchronized fun forgetPc(pin: String) {
        if (state.value.fingerprint == pin) stop()
        val pcs = LinkedPcs.forget(state.value.linkedPcs, pin)
        if (savePcs(pcs)) update { it.copy(linkedPcs = pcs) }
        else update { it.copy(message = "No se pudo olvidar la PC. Inténtalo otra vez.") }
    }
    /** Arrives before the PC allows the camera, so no video is being sent yet. */
    @Synchronized private fun pcInformed(video: VideoSupport?) {
        pcVideo = video
        val profiles = sharedProfiles(cameraProfiles, video)
        if (cameraProfiles.isNotEmpty() && profiles.isEmpty()) { captureFailed("La PC no puede recibir ninguna calidad de esta cámara. Actualiza FaroLink en los dos equipos."); return }
        val selected = state.value.selectedProfile; val profile = profileForCamera(selected, profiles)
        lastWorkingProfile = lastWorkingForCamera(lastWorkingProfile, profile, profiles)
        update { it.copy(profiles = profiles, selectedProfile = profile,
            profileStatus = if (profile == selected) it.profileStatus else "La PC no recibe la calidad anterior; se usará ${profile.width} × ${profile.height} a ${profile.fps} fps.") }
    }
    @Synchronized private fun connect(pin: String, proof: PairingTicket?) {
        val id = attempt.incrementAndGet()
        var peerKey: ByteArray? = null
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorClock.reset()
        update { it.copy(sessionId = id, session = SessionState.USB_CONNECTED, fingerprint = pin, message = "Esperando USB.", encodedFrames = 0, capturedFps = 0.0, encodedFps = 0.0) }
        connection.connect(pin, proof, state.value.deviceName,
            { message -> synchronized(this) { if (id == attempt.get()) update { it.copy(message = message) } } },
            { key -> synchronized(this) { if (id == attempt.get()) { peerKey = key; update { it.copy(session = SessionState.AWAITING_APPROVAL) } } } },
            { frame -> synchronized(this) { if (id == attempt.get()) {
                when (frame.type) {
                    FrameType.PAIRED -> {
                        val key = peerKey ?: throw ProtocolViolation("PC sin identidad autenticada")
                        check(KeyFingerprints.sha256(key) == pin)
                        val pcs = LinkedPcs.link(state.value.linkedPcs, pin, java.util.Base64.getEncoder().encodeToString(key))
                        check(savePcs(pcs)) { "No se pudo guardar el vínculo" }
                        update { it.copy(linkedPcs = pcs) }; ticket = null
                    }
                    FrameType.AUTHORIZATION_RESULT -> {
                        if (frame.payload.size != 1 || frame.payload[0].toInt() !in 0..1 || permitted) throw ProtocolViolation("Autorización inválida")
                        permitted = frame.payload[0].toInt() == 1
                        update { it.copy(session = if (permitted) SessionState.APPROVED else SessionState.REJECTED, message = if (permitted) "Permitido por Windows. Iniciando cámara." else "La PC rechazó la cámara.") }
                        if (!permitted) connection.stop()
                    }
                    FrameType.VIDEO_CONFIG_RESULT -> {
                        val reply = VideoConfigurationResult.decode(frame.payload)
                        if (reply.configuration == pendingConfiguration) {
                            if (!reply.accepted) recoverProfile(reply.configuration.profile, "La PC no aceptó esta calidad.")
                        }
                    }
                    FrameType.VIDEO_CONFIG_READY -> {
                        val configuration = VideoConfiguration.decode(frame.payload)
                        if (configuration == pendingConfiguration) {
                            captureGeneration++
                            pendingConfiguration = null
                            if (configuration.profile.fps == 60) stableFallbackProfile = fallbackProfile ?: stableFallbackProfile ?: lastWorkingProfile.takeIf { it != configuration.profile }
                            captureReady = true
                            lastWorkingProfile = configuration.profile; fallbackProfile = null
                            update { it.copy(profilePending = false, profileStatus = "Vídeo recibido. La aplicación de PC puede negociar otra resolución.") }
                        }
                    }
                    FrameType.AUDIO_DEVICES -> { val devices = AudioMessages.decodeDevices(frame.payload); update { it.copy(audioDevices = devices) } }
                    FrameType.CLOCK_PONG -> { val (sent, pc) = AudioMessages.decodePong(frame.payload); clockSync.onPong(sent, pc, nowUs()) }
                    FrameType.AUDIO_DATA -> onPcAudio(AudioMessages.decodeData(frame.payload))
                    FrameType.AUDIO_LOST -> onPcAudioLost(AudioMessages.decodeGeneration(frame.payload))
                    FrameType.STOP -> stop()
                    else -> throw ProtocolViolation("Mensaje de PC inesperado")
                }
            } } },
            { reason -> synchronized(this) { if (id == attempt.get()) {
                permitted = false; stopRecording("La conexión USB terminó."); closeCapture?.invoke(); pendingConfiguration = null; fallbackProfile = null; stableFallbackProfile = null; captureReady = false
                captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorClock.reset()
                update { it.copy(session = if (it.session == SessionState.REJECTED) SessionState.REJECTED else SessionState.DISCONNECTED, message = reason, profilePending = false, capturedFps = 0.0, encodedFps = 0.0, sentFps = 0.0, recordingSupported = false,
                    audioDevices = emptyList(), audioMode = if (it.audioMode == AudioMode.PC) AudioMode.NONE else it.audioMode, pcAudio = null) }
            } } },
            { peer -> synchronized(this) { if (id == attempt.get()) pcInformed(peer?.video) } })
    }
    @Synchronized fun <T> withCapturePermission(id: Long, action: () -> T): T? = if (permitted && attempt.get() == id) action() else null
    @Synchronized fun registerCapture(id: Long, close: () -> Unit): Boolean {
        if (!permitted || attempt.get() != id) return false
        closeCapture = close
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorClock.reset(); captureReady = false; lastCaptureArrival = 0
        val generation = ++captureGeneration
        val profile = state.value.selectedProfile
        viewModelScope.launch {
            delay(10_000)
            synchronized(this@FaroLinkViewModel) {
                if (permitted && attempt.get() == id && captureGeneration == generation && state.value.selectedProfile == profile) {
                    captureGeneration++
                    recoverProfile(profile, "La cámara no produjo vídeo con esta calidad.")
                }
            }
        }
        return true
    }
    @Synchronized fun beginVideo(profile: VideoProfile, rotation: Int) {
        check(permitted)
        videoRotation = rotation
        val configuration = VideoConfiguration(profile, rotation, ++configurationGeneration)
        pendingConfiguration = configuration
        connection.send(ProtocolFrame(FrameType.VIDEO_CONFIG, configuration.encode()))
    }
    @Synchronized fun captureProfileFailed(profile: VideoProfile, message: String) {
        if (state.value.selectedProfile != profile) return
        recoverProfile(profile, message)
    }
    @Synchronized private fun recoverProfile(failed: VideoProfile, message: String) {
        captureGeneration++
        val fallback = fallbackProfile ?: stableFallbackProfile ?: if (failed != lastWorkingProfile) lastWorkingProfile else null
        fallbackProfile = null; stableFallbackProfile = null; pendingConfiguration = null; captureReady = false
        if (fallback != null && fallback != failed && permitted) {
            lastWorkingProfile = fallback
            update { it.copy(selectedProfile = fallback, profilePending = true, profileStatus = "$message Recuperando calidad anterior…") }
        } else captureFailed(message)
    }
    @Synchronized fun noteCapturedFrame(sensorTimestamp: Long? = null) {
        if (!permitted) return
        val now = System.nanoTime()
        lastCaptureArrival = now
        if (sensorTimestamp == null) captureRate.mark(now) else sensorClock.toNanoTime(sensorTimestamp, now)?.let(captureRate::mark)
    }
    @Synchronized fun sendVideo(sample: VideoSample): Boolean {
        if (!permitted) return false
        val counted = sample.flags and 2 == 0
        if (counted) encodeRate.mark(System.nanoTime())
        val id = attempt.get()
        val sent = connection.offerVideo(sample) { synchronized(this) { if (permitted && attempt.get() == id && counted) sentRate.mark(System.nanoTime()) } }
        if (sent && sample.flags and 2 == 0) {
            if (state.value.session == SessionState.APPROVED) {
                connection.send(ProtocolFrame(FrameType.STREAM_STARTED))
                update { it.copy(session = SessionState.TRANSMITTING, message = "Transmitiendo por USB cifrado.") }
            }
            update { it.copy(encodedFrames = it.encodedFrames + 1) }
        }
        return sent
    }
    @Synchronized fun captureFailed(message: String) { runCatching { connection.send(ProtocolFrame(FrameType.ERROR)) }; stop(); update { it.copy(session = SessionState.FAILED, message = message) } }
    @Synchronized fun stop() {
        attempt.incrementAndGet(); captureGeneration++; permitted = false; stopRecording("La transmisión se detuvo."); closeCapture?.invoke(); connection.stop(); ticket = null
        captureRate.reset(); encodeRate.reset(); sentRate.reset(); sensorClock.reset(); fallbackProfile = null; stableFallbackProfile = null; pendingConfiguration = null; captureReady = false; lastCaptureArrival = 0
        update { it.copy(session = SessionState.DISCONNECTED, message = "Transmisión detenida.", scannerVisible = false, confirmFingerprint = false, connectionMode = null, capturedFps = 0.0, encodedFps = 0.0, sentFps = 0.0, profilePending = false, recordingSupported = false,
            audioDevices = emptyList(), audioMode = if (it.audioMode == AudioMode.PC) AudioMode.NONE else it.audioMode, pcAudio = null) }
    }
    override fun onCleared() { permitted = false; activeRecording?.stop(); if (Build.VERSION.SDK_INT >= 29) (streamRecorder as? StreamRecorder)?.stop(); closeCapture?.invoke(); connection.close() }
}
