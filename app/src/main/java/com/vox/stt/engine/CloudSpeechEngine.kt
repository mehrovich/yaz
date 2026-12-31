package com.vox.stt.engine

import android.os.SystemClock
import android.util.Base64
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.TranscriptionMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Zero-dependency Cloud Speech-to-Text engine supporting:
 * 1. Google Gemini API — auto-discovers the best available Flash audio model for your API key.
 * 2. Groq API (whisper-large-v3-turbo) — ~200ms ultra-fast cloud Whisper.
 */
class CloudSpeechEngine {

    @Volatile
    private var cachedGeminiModel: String? = null
    @Volatile
    private var cachedGeminiKeyHash: Int = 0
    private val rejectedModels = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Queries Google AI Studio's /v1beta/models endpoint with the user's API key
     * and ranks multimodal Flash models NEWEST-FIRST (e.g. 3.5/3.6/4.0 before deprecated 2.5/2.0).
     */
    suspend fun discoverRankedGeminiModels(apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val key = apiKey.trim()
            if (key.isEmpty()) throw IllegalStateException("Please enter your Gemini API key")

            val url = URL("https://generativelanguage.googleapis.com/v1beta/models?key=$key")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
            }

            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                if (code !in 200..299) {
                    val err = runCatching {
                        JSONObject(body).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty().ifEmpty { "HTTP $code" }
                    throw IllegalStateException("Invalid Gemini key: $err")
                }

                val modelsArr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                val candidates = ArrayList<String>()
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val rawName = m.optString("name", "").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    var supportsGen = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") {
                                supportsGen = true
                                break
                            }
                        }
                    }
                    if (!supportsGen || rawName.isEmpty()) continue
                    val lower = rawName.lowercase()
                    if (!lower.startsWith("gemini-")) continue
                    if (lower.contains("embedding") || lower.contains("imagen") ||
                        lower.contains("veo") || lower.contains("tts") ||
                        lower.contains("image") || lower.contains("aqa") ||
                        lower.contains("robotics") || lower.contains("computer-use") ||
                        lower.contains("live") || lower.contains("audio-dialog")
                    ) continue
                    candidates.add(rawName)
                }

                val versionRegex = Regex("""gemini-(\d+)(?:\.(\d+))?""")
                fun score(name: String): Int {
                    val lower = name.lowercase()
                    var s = 0
                    val match = versionRegex.find(lower)
                    if (match != null) {
                        val major = match.groupValues[1].toIntOrNull() ?: 0
                        val minor = match.groupValues[2].toIntOrNull() ?: 0
                        s += major * 1000 + minor * 100
                    } else if (lower.contains("flash-latest")) {
                        s += 3800 // Alias for latest Flash
                    }
                    if (lower.contains("transcribe")) s += 800 // Dedicated Gemini speech-to-text model (e.g. gemini-3.5-transcribe)
                    if (lower.contains("flash")) s += 400
                    if (lower.contains("flash-lite")) s += 30
                    if (!lower.contains("exp") && !lower.contains("preview")) s += 20
                    if (lower.contains("thinking")) s -= 50
                    return s
                }

                val ranked = candidates
                    .filterNot { it in rejectedModels }
                    .sortedByDescending { score(it) }

                if (ranked.isNotEmpty()) ranked else listOf("gemini-3.5-transcribe", "gemini-3.5-flash-lite", "gemini-flash-latest")
            } finally {
                conn.disconnect()
            }
        }

    suspend fun discoverBestGeminiModel(apiKey: String, forceRefresh: Boolean = false): String {
        val key = apiKey.trim()
        val keyHash = key.hashCode()
        if (cachedGeminiKeyHash != keyHash) {
            rejectedModels.clear()
            cachedGeminiModel = null
            cachedGeminiKeyHash = keyHash
        }
        if (!forceRefresh && !cachedGeminiModel.isNullOrEmpty() && cachedGeminiModel !in rejectedModels) {
            return cachedGeminiModel!!
        }
        val best = discoverRankedGeminiModels(key).first()
        cachedGeminiModel = best
        return best
    }

    suspend fun transcribeWithGemini(
        samples: FloatArray,
        audioEngine: AudioEngine,
        apiKey: String,
        languageCode: String
    ): DecodeResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw IllegalStateException("Please enter & save your Gemini API key in Settings")

        val trimmed = audioEngine.trimSilence(samples)
        if (trimmed.size < AudioEngine.SAMPLE_RATE / 5) {
            return@withContext DecodeResult("", TranscriptionMetrics(0f, 0L, cachedGeminiModel ?: "gemini"))
        }

        val keyHash = key.hashCode()
        if (cachedGeminiKeyHash != keyHash) {
            rejectedModels.clear()
            cachedGeminiModel = null
            cachedGeminiKeyHash = keyHash
        }

        val ranked = buildList {
            cachedGeminiModel?.takeIf { it !in rejectedModels }?.let { add(it) }
            discoverRankedGeminiModels(key).forEach { if (it !in this) add(it) }
        }

        val suggestedRegex = Regex("""models/([a-zA-Z0-9._-]+)""")
        var lastError: Exception? = null
        val tried = HashSet<String>()
        val queue = ArrayDeque(ranked.take(5))

        while (queue.isNotEmpty()) {
            val modelName = queue.removeFirst()
            if (!tried.add(modelName)) continue
            try {
                val res = callGeminiGenerateContent(trimmed, key, modelName, languageCode)
                cachedGeminiModel = modelName
                return@withContext res
            } catch (e: Exception) {
                lastError = e
                val msg = e.message.orEmpty()
                val isModelUnavailable = msg.contains("no longer available", true) ||
                    msg.contains("not found", true) ||
                    msg.contains("not supported", true) ||
                    msg.contains("404")
                if (isModelUnavailable) {
                    rejectedModels.add(modelName)
                    if (cachedGeminiModel == modelName) cachedGeminiModel = null
                    // If Google's error message explicitly suggests a replacement model, try it NEXT!
                    val suggested = suggestedRegex.findAll(msg)
                        .map { it.groupValues[1].trimEnd('.', ',', ')') }
                        .firstOrNull { it != modelName && it !in tried }
                    if (suggested != null) {
                        queue.addFirst(suggested)
                    }
                    continue
                }
                throw e
            }
        }
        throw lastError ?: IllegalStateException("No working Gemini model found")
    }

    private fun callGeminiGenerateContent(
        trimmed: FloatArray,
        key: String,
        modelName: String,
        languageCode: String
    ): DecodeResult {
        val startMs = SystemClock.elapsedRealtime()
        val wavBytes = floatPcmToWav(trimmed, AudioEngine.SAMPLE_RATE)
        val audioB64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)

        val langHint = when (languageCode) {
            "fa" -> "The speaker is speaking Persian (Farsi), possibly with some English technical terms."
            "en" -> "The speaker is speaking English."
            "" -> "Auto-detect the spoken language (most likely Persian or English)."
            else -> "The speaker is speaking language code '$languageCode'."
        }

        val prompt = """
            Transcribe this audio verbatim. $langHint
            Rules:
            - Output ONLY the exact transcribed text with zero commentary, quotes, or prefixes.
            - Keep natural spoken/colloquial phrasing (e.g. Persian colloquial forms like می‌خوام, می‌شه, نمی‌دونم with proper half-spaces).
            - Add accurate punctuation (؟ ? ، , .) and line breaks where natural.
            - If there is no speech, return an empty string.
        """.trimIndent()

        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", prompt))
                                .put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject()
                                            .put("mimeType", "audio/wav")
                                            .put("data", audioB64)
                                    )
                                )
                        )
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().put("temperature", 0.0)
            )
        }

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$key")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(respText).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifEmpty { "HTTP $code" }
                throw IllegalStateException("Gemini ($modelName): $errMsg")
            }

            val json = JSONObject(respText)
            val text = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                ?.trim()
                .orEmpty()

            val elapsed = SystemClock.elapsedRealtime() - startMs
            return DecodeResult(
                text = text,
                metrics = TranscriptionMetrics(
                    audioDurationSec = trimmed.size / AudioEngine.SAMPLE_RATE.toFloat(),
                    inferenceTimeMs = elapsed,
                    modelId = modelName
                )
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun transcribeWithGroq(
        samples: FloatArray,
        audioEngine: AudioEngine,
        apiKey: String,
        languageCode: String
    ): DecodeResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) throw IllegalStateException("Please enter & save your Groq API key in Settings")

        val trimmed = audioEngine.trimSilence(samples)
        if (trimmed.size < AudioEngine.SAMPLE_RATE / 5) {
            return@withContext DecodeResult("", TranscriptionMetrics(0f, 0L, "groq-whisper-turbo"))
        }

        val startMs = SystemClock.elapsedRealtime()
        val wavBytes = floatPcmToWav(trimmed, AudioEngine.SAMPLE_RATE)
        val boundary = "----VoxBoundary${System.currentTimeMillis()}"

        val url = URL("https://api.groq.com/openai/v1/audio/transcriptions")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(conn.outputStream).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }

                writeField("model", "whisper-large-v3-turbo")
                writeField("response_format", "json")
                if (languageCode.isNotEmpty()) {
                    writeField("language", languageCode)
                }

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wavBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(respText).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifEmpty { "HTTP $code" }
                throw IllegalStateException("Groq error: $errMsg")
            }

            val text = JSONObject(respText).optString("text", "").trim()
            val elapsed = SystemClock.elapsedRealtime() - startMs
            DecodeResult(
                text = text,
                metrics = TranscriptionMetrics(
                    audioDurationSec = trimmed.size / AudioEngine.SAMPLE_RATE.toFloat(),
                    inferenceTimeMs = elapsed,
                    modelId = "groq-whisper-turbo"
                )
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun floatPcmToWav(samples: FloatArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())

        val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-1f, 1f)
            pcm.putShort((clamped * 32767f).roundToInt().toShort())
        }
        out.write(pcm.array())
        return out.toByteArray()
    }
}
