package com.vox.stt.engine

import android.os.Process
import android.os.SystemClock
import com.vox.stt.data.ResolvedModelPaths
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.concurrent.Executors

data class TinyAsrTranscriptUpdate(
    val committedText: String,
    val previewText: String
) {
    val fullText: String
        get() = when {
            previewText.isEmpty() -> committedText
            committedText.isEmpty() -> previewText
            else -> "$committedText $previewText"
        }
}

/**
 * Lightweight on-device streaming ASR engine backed by Telegram's TinyASR (INT4 Zipformer, Rust/C API).
 * Supports real-time partial updates, built-in Silero VAD, punctuation, and full-context second pass on finish.
 */
class TinyAsrEngine {

    companion object {
        init {
            System.loadLibrary("tinyasr_jni")
        }
    }

    private external fun nativeLoad(asrPath: String, vadPath: String, threads: Int): Long
    private external fun nativeFree(handle: Long)
    private external fun nativeLangCount(handle: Long): Int
    private external fun nativeLang(handle: Long, index: Int): String?
    private external fun nativeSessionNew(
        modelHandle: Long,
        lang: String,
        beam: Int,
        lowCpu: Boolean
    ): Long
    private external fun nativeSessionPush(sessionHandle: Long, pcm: FloatArray, length: Int): String?
    private external fun nativeSessionFinish(sessionHandle: Long): String?
    private external fun nativeSessionFree(sessionHandle: Long)

    private val inferenceDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            r.run()
        }, "VoxTinyAsrInference")
    }.asCoroutineDispatcher()

    private var modelHandle: Long = 0L
    private var sessionHandle: Long = 0L
    private var loadedModelId: String? = null
    private var loadedThreads: Int = -1
    private var supportedLangs: List<String> = emptyList()
    private val committed = StringBuilder()
    private var lastPreview: String = ""

    suspend fun loadModel(
        paths: ResolvedModelPaths,
        numThreads: Int
    ): ModelLoadResult = withContext(inferenceDispatcher) {
        val threads = numThreads.coerceIn(1, 8)
        if (modelHandle != 0L && loadedModelId == paths.spec.id && loadedThreads == threads) {
            return@withContext ModelLoadResult(0L, "tinyasr")
        }

        val startMs = SystemClock.elapsedRealtime()
        endSessionLocked()
        if (modelHandle != 0L) {
            nativeFree(modelHandle)
            modelHandle = 0L
        }

        val handle = nativeLoad(paths.encoderPath, paths.decoderPath, threads)
        modelHandle = handle
        loadedModelId = paths.spec.id
        loadedThreads = threads

        val count = nativeLangCount(handle)
        supportedLangs = buildList(count) {
            for (i in 0 until count) {
                nativeLang(handle, i)?.let(::add)
            }
        }

        ModelLoadResult(SystemClock.elapsedRealtime() - startMs, "tinyasr")
    }

    suspend fun startSession(
        languageCode: String,
        beam: Int = 4
    ) = withContext(inferenceDispatcher) {
        if (modelHandle == 0L) throw IllegalStateException("TinyASR model not loaded")
        endSessionLocked()
        committed.clear()
        lastPreview = ""

        val lang = resolveSessionLanguage(languageCode)
        sessionHandle = nativeSessionNew(modelHandle, lang, beam, lowCpu = false)
    }

    suspend fun push(samples: FloatArray): TinyAsrTranscriptUpdate? = withContext(inferenceDispatcher) {
        val s = sessionHandle
        if (s == 0L || samples.isEmpty()) return@withContext null
        val json = nativeSessionPush(s, samples, samples.size) ?: return@withContext null
        applyEvents(json)
    }

    suspend fun finish(): TinyAsrTranscriptUpdate = withContext(inferenceDispatcher) {
        val s = sessionHandle
        if (s == 0L) return@withContext TinyAsrTranscriptUpdate(committed.toString().trim(), "")
        try {
            val json = nativeSessionFinish(s)
            if (json != null) {
                applyEvents(json)
            } else {
                TinyAsrTranscriptUpdate(committed.toString().trim(), "")
            }
        } finally {
            endSessionLocked()
        }
    }

    suspend fun endSession() = withContext(inferenceDispatcher) {
        endSessionLocked()
    }

    suspend fun release() = withContext(inferenceDispatcher) {
        endSessionLocked()
        if (modelHandle != 0L) {
            nativeFree(modelHandle)
            modelHandle = 0L
        }
        loadedModelId = null
        supportedLangs = emptyList()
    }

    private fun endSessionLocked() {
        if (sessionHandle != 0L) {
            nativeSessionFree(sessionHandle)
            sessionHandle = 0L
        }
    }

    /** TinyASR requires exactly ONE language supported by the loaded model pack. */
    private fun resolveSessionLanguage(requested: String): String {
        if (supportedLangs.isEmpty()) return requested.ifBlank { "fa" }
        val normalized = requested.lowercase()
        return supportedLangs.firstOrNull { it.lowercase() == normalized }
            ?: supportedLangs.firstOrNull { it.lowercase() == "fa" }
            ?: supportedLangs.first()
    }

    private fun applyEvents(json: String): TinyAsrTranscriptUpdate {
        val events = runCatching { JSONArray(json) }.getOrNull()
            ?: return TinyAsrTranscriptUpdate(committed.toString().trim(), lastPreview)

        var sawPartial = false
        var sawCommitOrReplace = false
        var nextPreview = ""

        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            when (ev.optString("type")) {
                "commit" -> {
                    sawCommitOrReplace = true
                    appendWords(committed, ev.optJSONArray("words"))
                }
                "replace" -> {
                    sawCommitOrReplace = true
                    committed.clear()
                    appendWords(committed, ev.optJSONArray("words"))
                }
                "partial" -> {
                    sawPartial = true
                    val sb = StringBuilder()
                    appendWords(sb, ev.optJSONArray("open"))
                    appendWords(sb, ev.optJSONArray("tail"))
                    nextPreview = sb.toString().trim()
                }
            }
        }

        // Preserve previous partial when push() emits no new events (prevents flash-to-blank!)
        if (sawPartial) {
            lastPreview = nextPreview
        } else if (sawCommitOrReplace) {
            lastPreview = ""
        }

        return TinyAsrTranscriptUpdate(committed.toString().trim(), lastPreview)
    }

    private fun appendWords(target: StringBuilder, words: JSONArray?) {
        if (words == null) return
        for (i in 0 until words.length()) {
            val w = words.optJSONObject(i) ?: continue
            val text = w.optString("text")
            if (text.isEmpty()) continue
            val join = w.optBoolean("join", false)
            if (!join && target.isNotEmpty() && !target.endsWith(' ') && !target.endsWith('\n')) {
                target.append(' ')
            }
            target.append(text)
        }
    }
}
