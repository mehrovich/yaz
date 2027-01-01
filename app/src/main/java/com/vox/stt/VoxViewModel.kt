package com.vox.stt

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.AppSettings
import com.vox.stt.data.LocalStore
import com.vox.stt.data.ModelArch
import com.vox.stt.data.ModelCatalog
import com.vox.stt.data.ModelManager
import com.vox.stt.data.TranscriptionItem
import com.vox.stt.data.TranscriptionMetrics
import com.vox.stt.data.UpdateChecker
import com.vox.stt.data.WhisperModelSpec
import com.vox.stt.engine.CloudSpeechEngine
import com.vox.stt.engine.LiveSpeechEngine
import com.vox.stt.engine.SmartTextFormatter
import com.vox.stt.engine.TinyAsrEngine
import com.vox.stt.engine.WhisperEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

enum class EngineState {
    IDLE,
    LOADING_MODEL,
    READY,
    RECORDING,
    TRANSCRIBING,
    NO_MODEL,
    ERROR
}

@Immutable
data class DownloadState(
    val modelId: String,
    val progress: Float,
    val statusText: String
)

@Immutable
data class VoxUiState(
    val engineState: EngineState = EngineState.READY,
    val statusMessage: String = "Live Streaming Ready",
    val transcript: String = "",
    val isPreviewText: Boolean = false,
    val lastMetrics: TranscriptionMetrics? = null,
    val modelLoadTimeMs: Long? = null,
    val activeProvider: String = "cpu",
    val activeGeminiModel: String? = null,
    val isVerifyingGemini: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val installedModels: Set<String> = emptySet(),
    val downloadState: DownloadState? = null,
    val history: List<TranscriptionItem> = emptyList(),
    val toastMessage: String? = null
)

class VoxViewModel(application: Application) : AndroidViewModel(application) {

    private val store = LocalStore(application)
    private val modelManager = ModelManager(application)
    private val audioEngine = AudioEngine()
    private val whisperEngine get() = com.vox.stt.engine.EngineHolder.whisperEngine
    private val tinyAsrEngine get() = com.vox.stt.engine.EngineHolder.tinyAsrEngine
    private val liveEngine = LiveSpeechEngine(application)
    private val cloudEngine get() = com.vox.stt.engine.EngineHolder.cloudEngine

    // Unified timer & live waveform ring for both Live and Whisper engines
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val liveWaveLock = Any()
    private val liveWaveRing = FloatArray(AudioEngine.WAVEFORM_BARS)
    @Volatile
    private var liveAmp: Float = 0f

    fun readWaveform(dest: FloatArray) {
        if (_uiState.value.settings.engineMode == "live") {
            synchronized(liveWaveLock) {
                val len = min(dest.size, liveWaveRing.size)
                System.arraycopy(liveWaveRing, 0, dest, 0, len)
            }
        } else {
            audioEngine.readWaveform(dest)
        }
    }

    fun currentAmplitude(): Float {
        return if (_uiState.value.settings.engineMode == "live") {
            liveAmp
        } else {
            audioEngine.latestAmplitude
        }
    }

    private val _uiState = MutableStateFlow(VoxUiState())
    val uiState: StateFlow<VoxUiState> = _uiState.asStateFlow()

    private var phraseChannel: Channel<FloatArray>? = null
    private var streamConsumerJob: Job? = null
    private var offlinePreviewJob: Job? = null
    private var liveTimerJob: Job? = null
    private var liveStartMs: Long = 0L

    private var accumulatedText = StringBuilder()
    private var appendPrefix: String = ""
    private var accumulatedAudioSec = 0f
    private var accumulatedInferMs = 0L
    private var tinyAsrStartMs = 0L
    private var isTinyAsrSessionActive = false

    private fun mergeWithPrefix(newText: String): String {
        val cleanNew = newText.trim()
        if (appendPrefix.isEmpty()) return cleanNew
        if (cleanNew.isEmpty()) return appendPrefix
        val sep = if (appendPrefix.endsWith(" ") || appendPrefix.endsWith("\n")) "" else " "
        return "$appendPrefix$sep$cleanNew"
    }

    private var downloadJob: Job? = null
    private var loadJob: Job? = null

    init {
        val savedSettings = store.loadSettings()
        val installed = modelManager.installedModelIds()
        val effectiveModelId = when {
            savedSettings.selectedModelId in installed -> savedSettings.selectedModelId
            "tinyasr-fa" in installed -> "tinyasr-fa"
            "tinyasr-en-fa" in installed -> "tinyasr-en-fa"
            "whisper-turbo" in installed -> "whisper-turbo"
            "whisper-small" in installed -> "whisper-small"
            installed.isNotEmpty() -> installed.first()
            else -> savedSettings.selectedModelId
        }
        val effectiveEngine = when (savedSettings.engineMode) {
            "live" -> if (liveEngine.isAvailable) "live" else "whisper"
            "gemini" -> "gemini"
            "groq" -> "groq"
            else -> "whisper"
        }
        val settings = savedSettings.copy(
            engineMode = effectiveEngine,
            selectedModelId = effectiveModelId
        )
        store.saveSettings(settings)

        _uiState.update {
            it.copy(
                settings = settings,
                installedModels = installed,
                history = store.loadHistory()
            )
        }

        // Forward AudioEngine elapsedMs when not in Live mode
        viewModelScope.launch {
            audioEngine.elapsedMs.collect { ms ->
                if (_uiState.value.settings.engineMode != "live") {
                    _elapsedMs.value = ms
                }
            }
        }

        prepareActiveEngine()
    }

    fun refreshInstalledModels() {
        val installed = modelManager.installedModelIds()
        _uiState.update { it.copy(installedModels = installed) }
        if (_uiState.value.settings.engineMode == "whisper" &&
            _uiState.value.engineState == EngineState.NO_MODEL &&
            installed.isNotEmpty()
        ) {
            val nextId = if (_uiState.value.settings.selectedModelId in installed) {
                _uiState.value.settings.selectedModelId
            } else {
                installed.first()
            }
            selectModel(nextId)
        }
    }

    fun prepareActiveEngine() {
        val settings = _uiState.value.settings
        when (settings.engineMode) {
            "live" -> {
                loadJob?.cancel()
                if (liveEngine.isAvailable) {
                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "Live Streaming · Instant"
                        )
                    }
                } else {
                    setEngineMode("whisper")
                }
            }
            "gemini" -> {
                loadJob?.cancel()
                val hasKey = settings.geminiApiKey.isNotBlank()
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = if (hasKey) "Gemini 2.5 Flash ready" else "Add Gemini API key in Settings"
                    )
                }
            }
            "groq" -> {
                loadJob?.cancel()
                val hasKey = settings.groqApiKey.isNotBlank()
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = if (hasKey) "Groq Whisper Turbo ready" else "Add Groq API key in Settings"
                    )
                }
            }
            else -> loadActiveWhisperModel()
        }
    }

    private fun loadActiveWhisperModel() {
        val settings = _uiState.value.settings
        val spec = ModelCatalog.byId(settings.selectedModelId)
        val paths = modelManager.resolve(spec)
        if (paths == null) {
            _uiState.update {
                it.copy(
                    engineState = EngineState.NO_MODEL,
                    statusMessage = "Download ${spec.displayName} to start"
                )
            }
            return
        }

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    engineState = EngineState.LOADING_MODEL,
                    statusMessage = "Warming up ${spec.shortName}…"
                )
            }
            try {
                val res = if (spec.arch == ModelArch.TINYASR) {
                    tinyAsrEngine.loadModel(
                        paths = paths,
                        numThreads = settings.numThreads
                    )
                } else {
                    whisperEngine.loadModel(
                        paths = paths,
                        language = settings.languageCode,
                        numThreads = settings.numThreads,
                        provider = settings.provider
                    )
                }
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = "${spec.displayName} ready (${res.activeProvider.uppercase()})",
                        modelLoadTimeMs = if (res.loadTimeMs > 0) res.loadTimeMs else it.modelLoadTimeMs,
                        activeProvider = res.activeProvider
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        engineState = EngineState.ERROR,
                        statusMessage = "Load failed: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun toggleRecording(append: Boolean = false) {
        val mode = _uiState.value.settings.engineMode
        when (_uiState.value.engineState) {
            EngineState.READY -> {
                appendPrefix = if (append) _uiState.value.transcript.trim() else ""
                when (mode) {
                    "live" -> startLiveRecording()
                    "gemini", "groq" -> startCloudRecording()
                    else -> startWhisperRecording()
                }
            }
            EngineState.RECORDING -> when (mode) {
                "live" -> stopLiveRecording()
                "gemini", "groq" -> stopCloudAndTranscribe()
                else -> stopWhisperAndTranscribe()
            }
            EngineState.NO_MODEL -> showToast("Please download a model first")
            EngineState.LOADING_MODEL -> showToast("Model is warming up…")
            EngineState.TRANSCRIBING -> Unit
            EngineState.ERROR, EngineState.IDLE -> prepareActiveEngine()
        }
    }

    // ==================== CLOUD API ENGINE (GEMINI / GROQ) ====================

    private fun startCloudRecording() {
        val settings = _uiState.value.settings
        val hasKey = if (settings.engineMode == "gemini") {
            settings.geminiApiKey.isNotBlank()
        } else {
            settings.groqApiKey.isNotBlank()
        }
        if (!hasKey) {
            showToast("Add your ${if (settings.engineMode == "gemini") "Gemini" else "Groq"} API key in Settings")
            return
        }
        if (!audioEngine.start(enablePhraseStreaming = false, onPhraseReady = null)) {
            showToast("Could not open microphone")
            return
        }
        _uiState.update {
            it.copy(
                engineState = EngineState.RECORDING,
                statusMessage = if (settings.engineMode == "gemini") "Listening (Gemini)…" else "Listening (Groq)…",
                transcript = appendPrefix,
                isPreviewText = false,
                lastMetrics = null
            )
        }
    }

    private fun stopCloudAndTranscribe() {
        val samples = audioEngine.stop()
        val settings = _uiState.value.settings
        val isGemini = settings.engineMode == "gemini"

        _uiState.update {
            it.copy(
                engineState = EngineState.TRANSCRIBING,
                statusMessage = if (isGemini) "Transcribing with Gemini…" else "Transcribing with Groq…"
            )
        }

        viewModelScope.launch {
            try {
                val res = if (isGemini) {
                    cloudEngine.transcribeWithGemini(
                        samples = samples,
                        audioEngine = audioEngine,
                        apiKey = settings.geminiApiKey,
                        languageCode = settings.languageCode
                    )
                } else {
                    cloudEngine.transcribeWithGroq(
                        samples = samples,
                        audioEngine = audioEngine,
                        apiKey = settings.groqApiKey,
                        languageCode = settings.languageCode
                    )
                }

                val merged = mergeWithPrefix(res.text)
                appendPrefix = ""
                if (res.text.isNotEmpty()) {
                    val item = TranscriptionItem(
                        text = merged,
                        audioDurationSec = res.metrics.audioDurationSec,
                        inferenceTimeMs = res.metrics.inferenceTimeMs,
                        modelId = res.metrics.modelId,
                        language = settings.languageCode
                    )
                    val updatedHistory = (listOf(item) + _uiState.value.history).take(100)
                    store.saveHistory(updatedHistory)
                    if (settings.autoCopy) copyTextToClipboard(merged)

                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = if (isGemini) "Gemini 2.5 Flash ready" else "Groq Whisper Turbo ready",
                            transcript = merged,
                            isPreviewText = false,
                            lastMetrics = res.metrics,
                            history = updatedHistory,
                            toastMessage = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "No speech detected"
                        )
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Cloud transcription failed"
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = msg,
                        toastMessage = msg
                    )
                }
            }
        }
    }

    // ==================== LIVE STREAMING ENGINE ====================

    private fun startLiveRecording() {
        val settings = _uiState.value.settings
        accumulatedText = StringBuilder(appendPrefix)
        synchronized(liveWaveLock) { liveWaveRing.fill(0f) }
        liveAmp = 0f
        liveStartMs = SystemClock.elapsedRealtime()
        _elapsedMs.value = 0L

        liveTimerJob?.cancel()
        liveTimerJob = viewModelScope.launch {
            while (isActive) {
                _elapsedMs.value = SystemClock.elapsedRealtime() - liveStartMs
                delay(100L)
            }
        }

        _uiState.update {
            it.copy(
                engineState = EngineState.RECORDING,
                statusMessage = "Listening live…",
                transcript = appendPrefix,
                isPreviewText = false,
                lastMetrics = null
            )
        }

        liveEngine.start(settings.languageCode, object : LiveSpeechEngine.Callback {
            override fun onReady() {
                _uiState.update { it.copy(statusMessage = "Speak now…") }
            }

            override fun onRms(normalizedAmplitude: Float) {
                liveAmp = liveAmp * 0.45f + normalizedAmplitude * 0.55f
                synchronized(liveWaveLock) {
                    System.arraycopy(liveWaveRing, 1, liveWaveRing, 0, liveWaveRing.size - 1)
                    liveWaveRing[liveWaveRing.size - 1] = liveAmp
                }
            }

            override fun onPartial(text: String) {
                val combined = if (accumulatedText.isEmpty()) text else "$accumulatedText $text"
                _uiState.update {
                    it.copy(
                        transcript = combined,
                        isPreviewText = true
                    )
                }
            }

            override fun onFinalSegment(text: String) {
                val formatted = SmartTextFormatter.formatSegment(text, settings.languageCode)
                if (formatted.isEmpty()) return
                if (accumulatedText.isNotEmpty() && !formatted.startsWith("\n") && !accumulatedText.endsWith("\n")) {
                    accumulatedText.append(' ')
                }
                accumulatedText.append(formatted)
                val full = accumulatedText.toString()
                _uiState.update {
                    it.copy(
                        transcript = full,
                        isPreviewText = false
                    )
                }
            }

            override fun onError(message: String, fatal: Boolean) {
                if (fatal) {
                    liveTimerJob?.cancel()
                    liveAmp = 0f
                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = message,
                            toastMessage = message
                        )
                    }
                }
            }

            override fun onStopped() {
                finishLiveSession()
            }
        })
    }

    private fun stopLiveRecording() {
        liveTimerJob?.cancel()
        liveAmp = 0f
        liveEngine.stop()
    }

    private fun finishLiveSession() {
        liveTimerJob?.cancel()
        liveAmp = 0f
        val durationSec = ((SystemClock.elapsedRealtime() - liveStartMs) / 1000f).coerceAtLeast(0.1f)
        val finalText = accumulatedText.toString().trim()
        val settings = _uiState.value.settings

        if (finalText.isNotEmpty()) {
            val metrics = TranscriptionMetrics(
                audioDurationSec = durationSec,
                inferenceTimeMs = 50L, // Real-time streaming
                modelId = "live-stream"
            )
            val item = TranscriptionItem(
                text = finalText,
                audioDurationSec = durationSec,
                inferenceTimeMs = 50L,
                modelId = "live-stream",
                language = settings.languageCode
            )
            val updatedHistory = (listOf(item) + _uiState.value.history).take(100)
            store.saveHistory(updatedHistory)
            if (settings.autoCopy) {
                copyTextToClipboard(finalText)
            }
            _uiState.update {
                it.copy(
                    engineState = EngineState.READY,
                    statusMessage = "Live Streaming · Instant",
                    transcript = finalText,
                    isPreviewText = false,
                    lastMetrics = metrics,
                    history = updatedHistory,
                    toastMessage = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    engineState = EngineState.READY,
                    statusMessage = "Live Streaming · Instant",
                    isPreviewText = false
                )
            }
        }
    }

    // ==================== TINYASR STREAMING ENGINE ====================

    private fun startTinyAsrRecording(settings: AppSettings) {
        isTinyAsrSessionActive = true
        tinyAsrStartMs = SystemClock.elapsedRealtime()
        val channel = Channel<FloatArray>(Channel.UNLIMITED)
        phraseChannel = channel

        _uiState.update {
            it.copy(
                engineState = EngineState.RECORDING,
                statusMessage = "Listening offline (TinyASR)…",
                transcript = appendPrefix,
                isPreviewText = false,
                lastMetrics = null
            )
        }

        streamConsumerJob?.cancel()
        streamConsumerJob = viewModelScope.launch {
            try {
                tinyAsrEngine.startSession(settings.languageCode, beam = 4)
            } catch (e: Exception) {
                isTinyAsrSessionActive = false
                audioEngine.stop()
                channel.close()
                phraseChannel = null
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = "TinyASR start failed: ${e.message ?: "Unknown error"}",
                        toastMessage = e.message ?: "TinyASR start failed"
                    )
                }
                return@launch
            }

            // Batch incoming 32ms chunks slightly (~96ms) for efficient streaming pushes
            val batch = ArrayList<FloatArray>(4)
            var batchSamples = 0
            for (chunk in channel) {
                batch.add(chunk)
                batchSamples += chunk.size
                if (batchSamples < AudioEngine.SAMPLE_RATE / 10) {
                    val next = channel.tryReceive().getOrNull()
                    if (next != null) {
                        batch.add(next)
                        batchSamples += next.size
                    }
                    if (batchSamples < AudioEngine.SAMPLE_RATE / 10) continue
                }

                val merged = FloatArray(batchSamples)
                var pos = 0
                for (part in batch) {
                    System.arraycopy(part, 0, merged, pos, part.size)
                    pos += part.size
                }
                batch.clear()
                batchSamples = 0

                val update = runCatching { tinyAsrEngine.push(merged) }.getOrNull() ?: continue
                val text = mergeWithPrefix(update.fullText)
                if (text.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            transcript = text,
                            isPreviewText = update.previewText.isNotEmpty()
                        )
                    }
                }
            }

            // Flush any remaining buffered samples before finish
            if (batchSamples > 0) {
                val merged = FloatArray(batchSamples)
                var pos = 0
                for (part in batch) {
                    System.arraycopy(part, 0, merged, pos, part.size)
                    pos += part.size
                }
                runCatching { tinyAsrEngine.push(merged) }
            }
        }

        val started = audioEngine.start(
            enablePhraseStreaming = false,
            onPhraseReady = null,
            onAudioChunk = { chunk ->
                channel.trySend(chunk)
            }
        )
        if (!started) {
            isTinyAsrSessionActive = false
            channel.close()
            phraseChannel = null
            streamConsumerJob?.cancel()
            showToast("Could not open microphone")
            _uiState.update { it.copy(engineState = EngineState.READY) }
        }
    }

    private fun stopTinyAsrAndFinish() {
        isTinyAsrSessionActive = false
        audioEngine.stop()
        val channel = phraseChannel
        phraseChannel = null
        val finishStartMs = SystemClock.elapsedRealtime()
        val durationSec = ((finishStartMs - tinyAsrStartMs) / 1000f).coerceAtLeast(0.1f)

        _uiState.update {
            it.copy(
                engineState = EngineState.TRANSCRIBING,
                statusMessage = "Finishing…"
            )
        }

        viewModelScope.launch {
            try {
                channel?.close()
                streamConsumerJob?.join()
                val result = tinyAsrEngine.finish()
                val finalText = mergeWithPrefix(result.fullText)
                appendPrefix = ""
                val settings = _uiState.value.settings
                val inferMs = (SystemClock.elapsedRealtime() - finishStartMs).coerceAtLeast(1L)
                val metrics = TranscriptionMetrics(
                    audioDurationSec = durationSec,
                    inferenceTimeMs = inferMs,
                    modelId = settings.selectedModelId
                )

                if (finalText.isNotEmpty()) {
                    val item = TranscriptionItem(
                        text = finalText,
                        audioDurationSec = metrics.audioDurationSec,
                        inferenceTimeMs = metrics.inferenceTimeMs,
                        modelId = settings.selectedModelId,
                        language = settings.languageCode
                    )
                    val updatedHistory = (listOf(item) + _uiState.value.history).take(100)
                    store.saveHistory(updatedHistory)
                    if (settings.autoCopy) copyTextToClipboard(finalText)

                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "${ModelCatalog.byId(settings.selectedModelId).displayName} ready",
                            transcript = finalText,
                            isPreviewText = false,
                            lastMetrics = metrics,
                            history = updatedHistory,
                            toastMessage = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "No speech detected",
                            isPreviewText = false
                        )
                    }
                }
            } catch (e: Exception) {
                runCatching { tinyAsrEngine.endSession() }
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = "Error: ${e.message ?: "TinyASR failed"}",
                        isPreviewText = false
                    )
                }
            }
        }
    }

    // ==================== OFFLINE WHISPER ENGINE ====================

    private fun startWhisperRecording() {
        val settings = _uiState.value.settings
        val spec = ModelCatalog.byId(settings.selectedModelId)
        if (spec.arch == ModelArch.TINYASR) {
            startTinyAsrRecording(settings)
            return
        }
        isTinyAsrSessionActive = false
        accumulatedText = StringBuilder(appendPrefix)
        accumulatedAudioSec = 0f
        accumulatedInferMs = 0L

        val channel = Channel<FloatArray>(Channel.UNLIMITED)
        phraseChannel = channel

        val started = audioEngine.start(
            enablePhraseStreaming = settings.phraseStreaming,
            onPhraseReady = { chunk ->
                channel.trySend(chunk)
            }
        )
        if (!started) {
            channel.close()
            phraseChannel = null
            showToast("Could not open microphone")
            return
        }

        _uiState.update {
            it.copy(
                engineState = EngineState.RECORDING,
                statusMessage = "Listening offline…",
                transcript = appendPrefix,
                isPreviewText = false,
                lastMetrics = null
            )
        }

        streamConsumerJob?.cancel()
        streamConsumerJob = viewModelScope.launch {
            for (chunk in channel) {
                val isStillRecording = _uiState.value.engineState == EngineState.RECORDING
                val res = runCatching {
                    whisperEngine.transcribe(
                        samples = chunk,
                        audioEngine = audioEngine,
                        backgroundPriority = isStillRecording
                    )
                }.getOrNull() ?: continue

                if (res.text.isNotEmpty()) {
                    val formatted = SmartTextFormatter.formatSegment(res.text, settings.languageCode)
                    if (formatted.isNotEmpty()) {
                        if (accumulatedText.isNotEmpty() && !formatted.startsWith("\n") && !accumulatedText.endsWith("\n")) {
                            accumulatedText.append(' ')
                        }
                        accumulatedText.append(formatted)
                        accumulatedAudioSec += res.metrics.audioDurationSec
                        accumulatedInferMs += res.metrics.inferenceTimeMs

                        val currentText = accumulatedText.toString()
                        _uiState.update {
                            it.copy(
                                transcript = currentText,
                                isPreviewText = false,
                                lastMetrics = TranscriptionMetrics(
                                    audioDurationSec = accumulatedAudioSec,
                                    inferenceTimeMs = accumulatedInferMs,
                                    modelId = settings.selectedModelId
                                )
                            )
                        }
                    }
                }
            }
        }

        // Live mid-sentence offline preview ONLY for fast models (FastConformer / Base)
        offlinePreviewJob?.cancel()
        if (spec.arch == ModelArch.NEMO_CTC || spec.id == "whisper-base") {
            offlinePreviewJob = viewModelScope.launch {
                delay(750L)
                var lastLen = 0
                while (isActive && _uiState.value.engineState == EngineState.RECORDING) {
                    val snap = audioEngine.snapshotCurrentPhrase()
                    if (snap.size >= AudioEngine.SAMPLE_RATE / 2 && snap.size != lastLen) {
                        lastLen = snap.size
                        val res = runCatching {
                            whisperEngine.transcribe(snap, audioEngine, backgroundPriority = true)
                        }.getOrNull()
                        val preview = res?.text?.trim().orEmpty()
                        if (preview.isNotEmpty() && _uiState.value.engineState == EngineState.RECORDING) {
                            val combined = if (accumulatedText.isEmpty()) preview else "$accumulatedText $preview"
                            _uiState.update {
                                it.copy(
                                    transcript = combined,
                                    isPreviewText = true
                                )
                            }
                        }
                    }
                    delay(650L)
                }
            }
        }
    }

    private fun stopWhisperAndTranscribe() {
        if (isTinyAsrSessionActive) {
            stopTinyAsrAndFinish()
            return
        }
        offlinePreviewJob?.cancel()
        offlinePreviewJob = null
        val tailSamples = audioEngine.stop()
        val channel = phraseChannel
        phraseChannel = null

        _uiState.update {
            it.copy(
                engineState = EngineState.TRANSCRIBING,
                statusMessage = "Finishing…"
            )
        }

        viewModelScope.launch {
            try {
                if (channel != null) {
                    if (tailSamples.size >= AudioEngine.SAMPLE_RATE / 5) {
                        channel.trySend(tailSamples)
                    }
                    channel.close()
                    streamConsumerJob?.join()
                } else if (tailSamples.isNotEmpty()) {
                    val res = whisperEngine.transcribe(tailSamples, audioEngine, backgroundPriority = false)
                    if (res.text.isNotEmpty()) {
                        accumulatedText.append(res.text)
                        accumulatedAudioSec += res.metrics.audioDurationSec
                        accumulatedInferMs += res.metrics.inferenceTimeMs
                    }
                }

                val finalText = accumulatedText.toString().trim()
                val settings = _uiState.value.settings
                val metrics = TranscriptionMetrics(
                    audioDurationSec = accumulatedAudioSec,
                    inferenceTimeMs = accumulatedInferMs,
                    modelId = settings.selectedModelId
                )

                if (finalText.isNotEmpty()) {
                    val item = TranscriptionItem(
                        text = finalText,
                        audioDurationSec = metrics.audioDurationSec,
                        inferenceTimeMs = metrics.inferenceTimeMs,
                        modelId = settings.selectedModelId,
                        language = settings.languageCode
                    )
                    val updatedHistory = (listOf(item) + _uiState.value.history).take(100)
                    store.saveHistory(updatedHistory)

                    if (settings.autoCopy) {
                        copyTextToClipboard(finalText)
                    }

                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "${ModelCatalog.byId(settings.selectedModelId).displayName} ready",
                            transcript = finalText,
                            isPreviewText = false,
                            lastMetrics = metrics,
                            history = updatedHistory,
                            toastMessage = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            engineState = EngineState.READY,
                            statusMessage = "No speech detected",
                            isPreviewText = false
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        engineState = EngineState.READY,
                        statusMessage = "Error: ${e.message ?: "Transcription failed"}",
                        isPreviewText = false
                    )
                }
            }
        }
    }

    // ==================== SETTINGS & MODELS ====================

    fun setEngineMode(mode: String) {
        if (_uiState.value.engineState == EngineState.RECORDING ||
            _uiState.value.engineState == EngineState.TRANSCRIBING
        ) return
        val updated = _uiState.value.settings.copy(engineMode = mode)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        prepareActiveEngine()
    }

    fun selectModel(modelId: String) {
        if (_uiState.value.engineState == EngineState.RECORDING ||
            _uiState.value.engineState == EngineState.TRANSCRIBING
        ) return
        val updated = _uiState.value.settings.copy(
            engineMode = "whisper",
            selectedModelId = modelId
        )
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        prepareActiveEngine()
    }

    fun selectLanguage(langCode: String) {
        val updated = _uiState.value.settings.copy(languageCode = langCode)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        if (_uiState.value.settings.engineMode == "whisper" &&
            (_uiState.value.engineState == EngineState.READY || _uiState.value.engineState == EngineState.ERROR)
        ) {
            loadActiveWhisperModel()
        }
    }

    fun setThreads(threads: Int) {
        val updated = _uiState.value.settings.copy(numThreads = threads.coerceIn(1, 8))
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        if (_uiState.value.settings.engineMode == "whisper" && _uiState.value.engineState == EngineState.READY) {
            loadActiveWhisperModel()
        }
    }

    fun setProvider(provider: String) {
        val updated = _uiState.value.settings.copy(provider = provider)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        if (_uiState.value.settings.engineMode == "whisper") {
            loadActiveWhisperModel()
        }
    }

    fun setPhraseStreaming(enabled: Boolean) {
        val updated = _uiState.value.settings.copy(phraseStreaming = enabled)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun setAutoCopy(enabled: Boolean) {
        val updated = _uiState.value.settings.copy(autoCopy = enabled)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        val updated = _uiState.value.settings.copy(useDynamicColor = enabled)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun completeOnboarding() {
        val updated = _uiState.value.settings.copy(onboardingDone = true)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
        prepareActiveEngine()
    }

    fun checkForUpdates(onUpdateFound: (url: String) -> Unit) {
        val currentVersion = runCatching {
            val ctx = getApplication<Application>()
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
        showToast("Checking GitHub releases…")
        viewModelScope.launch {
            UpdateChecker.checkLatest(currentVersion)
                .onSuccess { rel ->
                    if (rel.isNewer) {
                        showToast("Update available: ${rel.latestTag}")
                        onUpdateFound(rel.htmlUrl)
                    } else {
                        showToast("You're up to date ($currentVersion)")
                    }
                }
                .onFailure {
                    showToast("No release published yet")
                }
        }
    }

    fun saveGeminiApiKey(key: String) {
        val trimmed = key.trim()
        val updated = _uiState.value.settings.copy(geminiApiKey = trimmed)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated, activeGeminiModel = null) }

        if (trimmed.isEmpty()) {
            showToast("Gemini API key cleared")
            prepareActiveEngine()
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingGemini = true) }
            try {
                val bestModel = cloudEngine.discoverBestGeminiModel(trimmed, forceRefresh = true)
                _uiState.update {
                    it.copy(
                        isVerifyingGemini = false,
                        activeGeminiModel = bestModel,
                        statusMessage = "Gemini ready ($bestModel)",
                        toastMessage = "Saved · Auto-selected $bestModel"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isVerifyingGemini = false,
                        toastMessage = "Saved, verify failed: ${e.message ?: "Check network/key"}"
                    )
                }
            }
        }
    }

    fun saveGroqApiKey(key: String) {
        val trimmed = key.trim()
        val updated = _uiState.value.settings.copy(groqApiKey = trimmed)
        store.saveSettings(updated)
        _uiState.update {
            it.copy(
                settings = updated,
                toastMessage = if (trimmed.isNotEmpty()) "Groq API key saved" else "Groq API key cleared"
            )
        }
        if (_uiState.value.settings.engineMode == "groq") {
            prepareActiveEngine()
        }
    }

    fun setThemeMode(mode: String) {
        val updated = _uiState.value.settings.copy(themeMode = mode)
        store.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun downloadModel(spec: WhisperModelSpec) {
        if (downloadJob?.isActive == true) {
            showToast("Another download is in progress")
            return
        }
        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(downloadState = DownloadState(spec.id, 0f, "Starting…"))
            }
            try {
                modelManager.downloadModel(spec) { pct, text ->
                    _uiState.update {
                        it.copy(downloadState = DownloadState(spec.id, pct, text))
                    }
                }
                val installed = modelManager.installedModelIds()
                _uiState.update {
                    it.copy(
                        installedModels = installed,
                        downloadState = null,
                        toastMessage = "${spec.displayName} downloaded"
                    )
                }
                selectModel(spec.id)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(downloadState = null) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        downloadState = null,
                        toastMessage = "Download failed: ${e.message ?: "Network error"}"
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        _uiState.update { it.copy(downloadState = null) }
    }

    fun deleteModel(spec: WhisperModelSpec) {
        if (_uiState.value.engineState == EngineState.RECORDING ||
            _uiState.value.engineState == EngineState.TRANSCRIBING
        ) return
        modelManager.deleteModel(spec)
        val installed = modelManager.installedModelIds()
        _uiState.update { it.copy(installedModels = installed) }
        if (_uiState.value.settings.selectedModelId == spec.id &&
            _uiState.value.settings.engineMode == "whisper"
        ) {
            if (installed.isNotEmpty()) {
                selectModel(installed.first())
            } else {
                prepareActiveEngine()
            }
        }
    }

    fun updateTranscript(newText: String) {
        _uiState.update {
            it.copy(transcript = newText, isPreviewText = false)
        }
    }

    fun clearTranscript() {
        appendPrefix = ""
        _uiState.update {
            it.copy(transcript = "", lastMetrics = null, isPreviewText = false)
        }
    }

    fun selectHistoryItem(item: TranscriptionItem) {
        _uiState.update {
            it.copy(
                transcript = item.text,
                isPreviewText = false,
                lastMetrics = TranscriptionMetrics(
                    audioDurationSec = item.audioDurationSec,
                    inferenceTimeMs = item.inferenceTimeMs,
                    modelId = item.modelId
                )
            )
        }
    }

    fun deleteHistoryItem(id: String) {
        val updated = _uiState.value.history.filterNot { it.id == id }
        store.saveHistory(updated)
        _uiState.update { it.copy(history = updated) }
    }

    fun clearHistory() {
        store.saveHistory(emptyList())
        _uiState.update { it.copy(history = emptyList()) }
    }

    fun copyTextToClipboard(text: String) {
        if (text.isBlank()) return
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Yazdum Transcript", text))
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    override fun onCleared() {
        liveTimerJob?.cancel()
        liveEngine.destroy()
        phraseChannel?.close()
        streamConsumerJob?.cancel()
        downloadJob?.cancel()
        audioEngine.stop()
        if (isTinyAsrSessionActive) {
            isTinyAsrSessionActive = false
            viewModelScope.launch {
                runCatching { tinyAsrEngine.endSession() }
            }
        }
        super.onCleared()
    }
}
