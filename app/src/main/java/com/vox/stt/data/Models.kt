package com.vox.stt.data

import android.content.Context
import androidx.compose.runtime.Immutable
import com.vox.stt.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class ModelArch {
    WHISPER,
    NEMO_CTC,
    TINYASR
}

@Immutable
data class WhisperModelSpec(
    val id: String,
    val displayName: String,
    val shortName: String,
    val badge: String,
    val description: String,
    val approxSizeMb: Int,
    val arch: ModelArch = ModelArch.WHISPER,
    val encoderFile: String, // For NEMO_CTC, this holds model.onnx
    val decoderFile: String = "", // Empty for NEMO_CTC
    val tokensFile: String,
    val baseUrl: String,
    val gzipped: Boolean = false
)

object ModelCatalog {
    val models: List<WhisperModelSpec> = listOf(
        WhisperModelSpec(
            id = "tinyasr-fa",
            displayName = "TinyASR Persian",
            shortName = "TinyFA",
            badge = "34 MB",
            description = "Telegram INT4 Zipformer · Live streaming + punctuation (~100 MB RAM)",
            approxSizeMb = 36,
            arch = ModelArch.TINYASR,
            encoderFile = "fa.tzf",
            decoderFile = "silero_vad.onnx",
            tokensFile = "",
            baseUrl = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models",
            gzipped = true
        ),
        WhisperModelSpec(
            id = "tinyasr-en-fa",
            displayName = "TinyASR EN + FA",
            shortName = "TinyENFA",
            badge = "29 MB",
            description = "Telegram INT4 Zipformer · Bilingual English & Persian",
            approxSizeMb = 31,
            arch = ModelArch.TINYASR,
            encoderFile = "en-fa.tzf",
            decoderFile = "silero_vad.onnx",
            tokensFile = "",
            baseUrl = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models",
            gzipped = true
        ),
        WhisperModelSpec(
            id = "shenava-rizeh-v1.6",
            displayName = "Shenava Rizeh v1.6",
            shortName = "Rizeh",
            badge = "35 MB",
            description = "TinyASR TZF3 Persian fine-tune · Everyday speech + poetry",
            approxSizeMb = 36,
            arch = ModelArch.TINYASR,
            encoderFile = "shenava-rizeh-v1.6.tzf",
            decoderFile = "silero_vad.onnx",
            tokensFile = "",
            baseUrl = "https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.6/resolve/main",
            gzipped = false
        ),
        WhisperModelSpec(
            id = "fastconformer-fa",
            displayName = "FastConformer Persian",
            shortName = "FastFA",
            badge = "10x FAST",
            description = "NVIDIA NeMo 115M Persian · Ultra-fast offline (<200ms)",
            approxSizeMb = 437,
            arch = ModelArch.NEMO_CTC,
            encoderFile = "model.onnx",
            decoderFile = "",
            tokensFile = "tokens.txt",
            baseUrl = "https://huggingface.co/PersianML/Shenava-Koochik-v1.0-sherpa-onnx/resolve/main"
        ),
        WhisperModelSpec(
            id = "whisper-turbo-persian",
            displayName = "Whisper Turbo Persian",
            shortName = "TurboFA",
            badge = "BEST FA",
            description = "givia v6 fine-tune · Colloquial Persian + built-in punctuation",
            approxSizeMb = 990,
            arch = ModelArch.WHISPER,
            encoderFile = "persian-turbo-encoder.int8.onnx",
            decoderFile = "persian-turbo-decoder.int8.onnx",
            tokensFile = "persian-turbo-tokens.txt",
            baseUrl = ""
        ),
        WhisperModelSpec(
            id = "whisper-turbo",
            displayName = "Whisper Turbo",
            shortName = "Turbo",
            badge = "PRO",
            description = "Multilingual high accuracy · Heavy on mobile CPU",
            approxSizeMb = 1010,
            arch = ModelArch.WHISPER,
            encoderFile = "turbo-encoder.int8.onnx",
            decoderFile = "turbo-decoder.int8.onnx",
            tokensFile = "turbo-tokens.txt",
            baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/main"
        ),
        WhisperModelSpec(
            id = "whisper-small",
            displayName = "Whisper Small",
            shortName = "Small",
            badge = "BALANCED",
            description = "3.5x faster than Turbo · Multilingual",
            approxSizeMb = 250,
            arch = ModelArch.WHISPER,
            encoderFile = "small-encoder.int8.onnx",
            decoderFile = "small-decoder.int8.onnx",
            tokensFile = "small-tokens.txt",
            baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main"
        ),
        WhisperModelSpec(
            id = "whisper-base",
            displayName = "Whisper Base",
            shortName = "Base",
            badge = "FAST",
            description = "Sub-second speed · Best for English",
            approxSizeMb = 160,
            arch = ModelArch.WHISPER,
            encoderFile = "base-encoder.int8.onnx",
            decoderFile = "base-decoder.int8.onnx",
            tokensFile = "base-tokens.txt",
            baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main"
        )
    )

    fun byId(id: String): WhisperModelSpec = models.firstOrNull { it.id == id } ?: models.first()
}

@Immutable
data class LanguageOption(
    val code: String,
    val label: String,
    val shortLabel: String
)

object LanguageCatalog {
    val languages = listOf(
        LanguageOption("fa", "فارسی (Persian)", "فارسی"),
        LanguageOption("", "Auto-detect", "Auto"),
        LanguageOption("en", "English", "EN"),
        LanguageOption("ar", "العربية (Arabic)", "AR"),
        LanguageOption("tr", "Türkçe (Turkish)", "TR"),
        LanguageOption("de", "Deutsch (German)", "DE"),
        LanguageOption("fr", "Français (French)", "FR"),
        LanguageOption("es", "Español (Spanish)", "ES"),
        LanguageOption("ru", "Русский (Russian)", "RU")
    )

    fun byCode(code: String): LanguageOption =
        languages.firstOrNull { it.code == code } ?: languages.first()
}

@Immutable
data class TranscriptionMetrics(
    val audioDurationSec: Float,
    val inferenceTimeMs: Long,
    val modelId: String
) {
    val rtf: Float
        get() = if (audioDurationSec > 0.05f) {
            (inferenceTimeMs / 1000f) / audioDurationSec
        } else 0f
}

@Immutable
data class TranscriptionItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val audioDurationSec: Float,
    val inferenceTimeMs: Long,
    val modelId: String,
    val language: String
)

@Immutable
data class AppSettings(
    val engineMode: String = "whisper", // "live", "gemini", "groq", "whisper"
    val selectedModelId: String = "tinyasr-fa",
    val languageCode: String = "fa",
    val numThreads: Int = 4,
    val provider: String = "cpu", // "cpu", "xnnpack", "nnapi"
    val phraseStreaming: Boolean = true,
    val autoCopy: Boolean = false,
    val useDynamicColor: Boolean = false,
    val themeMode: String = "system",
    val analyticsEnabled: Boolean = BuildConfig.ANALYTICS_ENABLED_DEFAULT,
    val onboardingDone: Boolean = false,
    val geminiApiKey: String = "",
    val groqApiKey: String = ""
)

class LocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("vox_prefs", Context.MODE_PRIVATE)
    private val historyFile = File(context.filesDir, "history.json")

    fun loadSettings(): AppSettings = AppSettings(
        engineMode = prefs.getString("engine_mode", "whisper") ?: "whisper",
        selectedModelId = prefs.getString("model_id", "tinyasr-fa") ?: "tinyasr-fa",
        languageCode = prefs.getString("lang_code", "fa") ?: "fa",
        numThreads = prefs.getInt("num_threads", 4).coerceIn(1, 8),
        provider = prefs.getString("provider", "cpu") ?: "cpu",
        phraseStreaming = prefs.getBoolean("phrase_streaming", true),
        autoCopy = prefs.getBoolean("auto_copy", false),
        useDynamicColor = prefs.getBoolean("dynamic_color", false),
        themeMode = prefs.getString("theme_mode", "system") ?: "system",
        analyticsEnabled = prefs.getBoolean("analytics_enabled", BuildConfig.ANALYTICS_ENABLED_DEFAULT),
        onboardingDone = prefs.getBoolean("onboarding_done", false),
        geminiApiKey = prefs.getString("gemini_api_key", "") ?: "",
        groqApiKey = prefs.getString("groq_api_key", "") ?: ""
    )

    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putString("engine_mode", settings.engineMode)
            .putString("model_id", settings.selectedModelId)
            .putString("lang_code", settings.languageCode)
            .putInt("num_threads", settings.numThreads)
            .putString("provider", settings.provider)
            .putBoolean("phrase_streaming", settings.phraseStreaming)
            .putBoolean("auto_copy", settings.autoCopy)
            .putBoolean("dynamic_color", settings.useDynamicColor)
            .putString("theme_mode", settings.themeMode)
            .putBoolean("analytics_enabled", settings.analyticsEnabled)
            .putBoolean("onboarding_done", settings.onboardingDone)
            .putString("gemini_api_key", settings.geminiApiKey)
            .putString("groq_api_key", settings.groqApiKey)
            .apply()
    }

    fun loadHistory(): List<TranscriptionItem> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TranscriptionItem(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            text = o.optString("text", ""),
                            timestampMs = o.optLong("timestampMs", 0L),
                            audioDurationSec = o.optDouble("audioDurationSec", 0.0).toFloat(),
                            inferenceTimeMs = o.optLong("inferenceTimeMs", 0L),
                            modelId = o.optString("modelId", "whisper-turbo"),
                            language = o.optString("language", "fa")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveHistory(items: List<TranscriptionItem>) {
        runCatching {
            val arr = JSONArray()
            items.take(100).forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("text", item.text)
                        put("timestampMs", item.timestampMs)
                        put("audioDurationSec", item.audioDurationSec.toDouble())
                        put("inferenceTimeMs", item.inferenceTimeMs)
                        put("modelId", item.modelId)
                        put("language", item.language)
                    }
                )
            }
            historyFile.writeText(arr.toString())
        }
    }
}
