package com.vox.stt.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.math.max
import kotlin.math.min

/**
 * Ultra-low-latency streaming speech engine backed by Android's built-in SpeechRecognizer
 * (Google Streaming ASR).
 *
 * Key stability & smoothness optimizations:
 * - Reuses a single bound SpeechRecognizer instance across continuous phrases (no 400ms IPC re-bind stutter).
 * - Flushes uncommitted partial text if Google emits ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT so words are never lost.
 * - Enables Android 13+ neural auto-punctuation (EXTRA_ENABLE_FORMATTING).
 */
class LiveSpeechEngine(private val context: Context) {

    interface Callback {
        fun onReady()
        fun onRms(normalizedAmplitude: Float)
        fun onPartial(text: String)
        fun onFinalSegment(text: String)
        fun onError(message: String, fatal: Boolean)
        fun onStopped()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var cachedIntent: Intent? = null
    private var callback: Callback? = null

    @Volatile
    private var active = false
    private var currentLangCode: String = "fa"
    private var lastPartial: String = ""
    private var lastSpeechActivityMs: Long = 0L
    private var consecutiveBusyErrors = 0
    private var restartRunnable: Runnable? = null

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(languageCode: String, cb: Callback): Boolean {
        if (!isAvailable) {
            cb.onError("System speech recognition unavailable", fatal = true)
            return false
        }
        currentLangCode = languageCode
        callback = cb
        active = true
        lastPartial = ""
        lastSpeechActivityMs = android.os.SystemClock.elapsedRealtime()
        consecutiveBusyErrors = 0
        cachedIntent = buildRecognizerIntent(languageCode)

        mainHandler.post {
            ensureRecognizerBound()
            listenNextPhrase()
        }
        return true
    }

    fun stop() {
        active = false
        mainHandler.post {
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {
            }
            flushPendingPartial()
            destroyRecognizer()
            callback?.onStopped()
        }
    }

    fun destroy() {
        active = false
        callback = null
        mainHandler.post {
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null
            destroyRecognizer()
        }
    }

    private fun flushPendingPartial() {
        val pending = lastPartial.trim()
        if (pending.isNotEmpty()) {
            lastPartial = ""
            callback?.onFinalSegment(pending)
        }
    }

    private fun ensureRecognizerBound() {
        if (recognizer != null) return
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                consecutiveBusyErrors = 0
                if (active) callback?.onReady()
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                if (!active) return
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                if (norm > 0.35f) {
                    lastSpeechActivityMs = android.os.SystemClock.elapsedRealtime()
                }
                callback?.onRms(norm)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (!active) return
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Never lose words that were already streamed in partial results!
                        flushPendingPartial()
                        val silentMs = android.os.SystemClock.elapsedRealtime() - lastSpeechActivityMs
                        if (silentMs >= 25_000L) {
                            active = false
                            callback?.onStopped()
                        } else {
                            scheduleRestart(delayMs = 180L, recreate = false)
                        }
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveBusyErrors++
                        val shouldRecreate = consecutiveBusyErrors >= 2
                        scheduleRestart(delayMs = 220L, recreate = shouldRecreate)
                    }
                    SpeechRecognizer.ERROR_CLIENT -> {
                        flushPendingPartial()
                        scheduleRestart(delayMs = 150L, recreate = true)
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        active = false
                        callback?.onError("Microphone permission required", fatal = true)
                    }
                    SpeechRecognizer.ERROR_AUDIO -> {
                        active = false
                        callback?.onError("Microphone busy or unavailable", fatal = true)
                    }
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        flushPendingPartial()
                        active = false
                        callback?.onError("Network error (switch to Offline Whisper)", fatal = true)
                    }
                    else -> {
                        flushPendingPartial()
                        scheduleRestart(delayMs = 180L, recreate = true)
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                val fallback = lastPartial.trim()
                lastPartial = ""

                val committed = best.ifEmpty { fallback }
                if (committed.isNotEmpty()) {
                    lastSpeechActivityMs = android.os.SystemClock.elapsedRealtime()
                    callback?.onFinalSegment(committed)
                }
                if (active) {
                    scheduleRestart(delayMs = 120L, recreate = false)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!active) return
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = matches?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotEmpty()) {
                    lastSpeechActivityMs = android.os.SystemClock.elapsedRealtime()
                    lastPartial = partial
                    callback?.onPartial(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        recognizer = sr
    }

    private fun listenNextPhrase() {
        if (!active) return
        val intent = cachedIntent ?: buildRecognizerIntent(currentLangCode).also { cachedIntent = it }
        try {
            ensureRecognizerBound()
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            destroyRecognizer()
            try {
                ensureRecognizerBound()
                recognizer?.startListening(intent)
            } catch (e2: Exception) {
                active = false
                callback?.onError(e2.message ?: "Failed to start speech recognizer", fatal = true)
            }
        }
    }

    private fun buildRecognizerIntent(langCode: String): Intent {
        val locale = mapLanguageToBcp47(langCode)
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY
                )
            }
            if (locale.isNotEmpty()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, locale)
                putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("en-US", "fa-IR"))
            }
            // Maximum silence thresholds so breathing or thinking mid-sentence never cuts you off
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 30_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 25_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 120_000L)
        }
    }

    private fun scheduleRestart(delayMs: Long, recreate: Boolean) {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            if (!active) return@Runnable
            if (recreate) destroyRecognizer()
            listenNextPhrase()
        }
        restartRunnable = r
        mainHandler.postDelayed(r, max(16L, min(delayMs, 500L)))
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    companion object {
        fun mapLanguageToBcp47(code: String): String = when (code) {
            "fa" -> "fa-IR"
            "en" -> "en-US"
            "ar" -> "ar-SA"
            "tr" -> "tr-TR"
            "de" -> "de-DE"
            "fr" -> "fr-FR"
            "es" -> "es-ES"
            "ru" -> "ru-RU"
            else -> ""
        }
    }
}
