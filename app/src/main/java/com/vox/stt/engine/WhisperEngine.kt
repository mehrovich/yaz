package com.vox.stt.engine

import android.os.Process
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.ModelArch
import com.vox.stt.data.ResolvedModelPaths
import com.vox.stt.data.TranscriptionMetrics
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

data class DecodeResult(
    val text: String,
    val metrics: TranscriptionMetrics
)

data class ModelLoadResult(
    val loadTimeMs: Long,
    val activeProvider: String
)

/**
 * High-performance on-device Whisper engine backed by sherpa-onnx + ONNX Runtime (ARM64 INT8).
 *
 * Optimizations:
 * - tailPaddings = -1 (optimal native default, avoids extra padding frames)
 * - Supports CPU, XNNPACK (ARM64 NEON/i8mm), and NNAPI with safe automatic fallback
 * - Dual-priority scheduling: background priority during live phrase streaming (120Hz UI),
 *   favorable priority during final stop-decode (boosts big Cortex-A78 cores immediately).
 */
class WhisperEngine {

    private val inferenceDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            r.run()
        }, "VoxWhisperInference")
    }.asCoroutineDispatcher()

    private var recognizer: OfflineRecognizer? = null
    private var loadedModelId: String? = null
    private var loadedLanguage: String? = null
    private var loadedThreads: Int = -1
    private var loadedProvider: String = "cpu"

    suspend fun loadModel(
        paths: ResolvedModelPaths,
        language: String,
        numThreads: Int,
        provider: String
    ): ModelLoadResult = withContext(inferenceDispatcher) {
        if (recognizer != null &&
            loadedModelId == paths.spec.id &&
            loadedLanguage == language &&
            loadedThreads == numThreads &&
            loadedProvider == provider
        ) {
            return@withContext ModelLoadResult(0L, loadedProvider)
        }

        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val startMs = SystemClock.elapsedRealtime()
        recognizer?.release()
        recognizer = null

        val effectiveProvider = try {
            recognizer = buildRecognizer(paths, language, numThreads, provider)
            provider
        } catch (_: Exception) {
            // Safe fallback to CPU if NNAPI/XNNPACK fails on this model/driver
            recognizer = buildRecognizer(paths, language, numThreads, "cpu")
            "cpu"
        }

        loadedModelId = paths.spec.id
        loadedLanguage = language
        loadedThreads = numThreads
        loadedProvider = effectiveProvider
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        ModelLoadResult(SystemClock.elapsedRealtime() - startMs, effectiveProvider)
    }

    private fun buildRecognizer(
        paths: ResolvedModelPaths,
        language: String,
        numThreads: Int,
        provider: String
    ): OfflineRecognizer {
        val modelConfig = when (paths.spec.arch) {
            ModelArch.NEMO_CTC -> OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = paths.encoderPath),
                tokens = paths.tokensPath,
                numThreads = numThreads.coerceIn(1, 8),
                debug = false,
                provider = provider
            )
            ModelArch.WHISPER -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = paths.encoderPath,
                    decoder = paths.decoderPath,
                    language = language,
                    task = "transcribe",
                    tailPaddings = -1
                ),
                tokens = paths.tokensPath,
                numThreads = numThreads.coerceIn(1, 8),
                debug = false,
                provider = provider
            )
            ModelArch.TINYASR -> throw IllegalArgumentException("Use TinyAsrEngine for TinyASR models")
        }

        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(
                sampleRate = AudioEngine.SAMPLE_RATE,
                featureDim = 80
            ),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )

        return OfflineRecognizer(assetManager = null, config = config)
    }

    /**
     * Decodes audio samples.
     * @param backgroundPriority true while recording is active (keeps 120Hz UI silky-smooth);
     *                           false after stop (boosts big cores for minimum wait time).
     */
    suspend fun transcribe(
        samples: FloatArray,
        audioEngine: AudioEngine,
        backgroundPriority: Boolean = false
    ): DecodeResult = withContext(inferenceDispatcher) {
        val rec = recognizer ?: throw IllegalStateException("Model not loaded")
        val modelId = loadedModelId ?: "unknown"

        val trimmed = audioEngine.trimSilence(samples)
        if (trimmed.size < AudioEngine.SAMPLE_RATE / 5) {
            return@withContext DecodeResult(
                text = "",
                metrics = TranscriptionMetrics(
                    audioDurationSec = samples.size / AudioEngine.SAMPLE_RATE.toFloat(),
                    inferenceTimeMs = 0L,
                    modelId = modelId
                )
            )
        }

        Process.setThreadPriority(
            if (backgroundPriority) Process.THREAD_PRIORITY_BACKGROUND
            else Process.THREAD_PRIORITY_MORE_FAVORABLE
        )

        val windows = audioEngine.splitIntoWhisperWindows(trimmed)
        val startMs = SystemClock.elapsedRealtime()
        val combined = StringBuilder()

        try {
            for (window in windows) {
                val stream = rec.createStream()
                try {
                    // Persian UTF-8 uses ~2-3 Whisper BPE tokens per character; sherpa-onnx's
                    // default (6 tokens/sec) truncates Persian after ~2-3 words!
                    runCatching { stream.setOption("max_tokens_per_second", "30") }
                    stream.acceptWaveform(window, AudioEngine.SAMPLE_RATE)
                    rec.decode(stream)
                    val part = rec.getResult(stream).text.trim()
                    if (part.isNotEmpty()) {
                        if (combined.isNotEmpty()) combined.append(' ')
                        combined.append(part)
                    }
                } finally {
                    stream.release()
                }
            }
        } finally {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        }

        val elapsed = SystemClock.elapsedRealtime() - startMs
        DecodeResult(
            text = combined.toString().trim(),
            metrics = TranscriptionMetrics(
                audioDurationSec = trimmed.size / AudioEngine.SAMPLE_RATE.toFloat(),
                inferenceTimeMs = elapsed,
                modelId = modelId
            )
        )
    }

    suspend fun release() = withContext(inferenceDispatcher) {
        recognizer?.release()
        recognizer = null
        loadedModelId = null
    }
}
