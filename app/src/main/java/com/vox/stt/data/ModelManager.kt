package com.vox.stt.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

data class ResolvedModelPaths(
    val spec: WhisperModelSpec,
    val encoderPath: String,
    val decoderPath: String,
    val tokensPath: String
)

class ModelManager(private val context: Context) {

    val modelsRoot: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val externalModelsRoot: File?
        get() = context.getExternalFilesDir(null)?.let { File(it, "models") }

    fun modelDir(spec: WhisperModelSpec): File = File(modelsRoot, spec.id)

    private fun candidateDirs(spec: WhisperModelSpec): List<File> =
        listOfNotNull(
            File(modelsRoot, spec.id),
            externalModelsRoot?.let { File(it, spec.id) }
        )

    private fun isValidDir(dir: File, spec: WhisperModelSpec): Boolean {
        val enc = File(dir, spec.encoderFile)
        if (spec.arch == ModelArch.TINYASR) {
            val vad = File(dir, spec.decoderFile)
            return enc.exists() && enc.length() > 1_000_000 &&
                vad.exists() && vad.length() > 100_000
        }
        val tok = File(dir, spec.tokensFile)
        val hasEncAndTok = enc.exists() && enc.length() > 1_000_000 &&
            tok.exists() && tok.length() > 500
        if (!hasEncAndTok) return false
        return if (spec.decoderFile.isEmpty()) {
            true
        } else {
            val dec = File(dir, spec.decoderFile)
            dec.exists() && dec.length() > 1_000_000
        }
    }

    fun isDownloaded(spec: WhisperModelSpec): Boolean =
        candidateDirs(spec).any { isValidDir(it, spec) }

    fun resolve(spec: WhisperModelSpec): ResolvedModelPaths? {
        val dir = candidateDirs(spec).firstOrNull { isValidDir(it, spec) } ?: return null
        return ResolvedModelPaths(
            spec = spec,
            encoderPath = File(dir, spec.encoderFile).absolutePath,
            decoderPath = if (spec.decoderFile.isEmpty()) "" else File(dir, spec.decoderFile).absolutePath,
            tokensPath = if (spec.tokensFile.isEmpty()) "" else File(dir, spec.tokensFile).absolutePath
        )
    }

    fun installedModelIds(): Set<String> =
        ModelCatalog.models.filter { isDownloaded(it) }.map { it.id }.toSet()

    fun deleteModel(spec: WhisperModelSpec): Boolean {
        var deleted = false
        candidateDirs(spec).forEach { if (it.exists() && it.deleteRecursively()) deleted = true }
        return deleted
    }

    suspend fun downloadModel(
        spec: WhisperModelSpec,
        onProgress: (progress: Float, statusText: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (spec.baseUrl.isBlank()) {
            throw IllegalStateException("${spec.displayName} is installed via Mac/USB (no direct ONNX URL)")
        }
        val dir = modelDir(spec).apply { mkdirs() }
        val isGzipped = spec.arch == ModelArch.TINYASR
        val files = listOf(spec.tokensFile, spec.encoderFile, spec.decoderFile)
            .filter { it.isNotEmpty() }
            .map { if (isGzipped) "$it.gz" else it }
        val totalApproxBytes = spec.approxSizeMb * 1024L * 1024L
        var downloadedAcrossAll = 0L

        for ((index, fileName) in files.withIndex()) {
            coroutineContext.ensureActive()
            val targetName = if (isGzipped) fileName.removeSuffix(".gz") else fileName
            val target = File(dir, targetName)
            if (target.exists() && target.length() > 1_000) {
                downloadedAcrossAll += target.length()
                continue
            }

            val tmp = File(dir, "$fileName.part")
            val url = URL("${spec.baseUrl}/$fileName")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }

            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code downloading $fileName")
                }

                val buffer = ByteArray(64 * 1024)
                var lastReportTime = 0L
                conn.inputStream.use { rawIn ->
                    val input = if (isGzipped) GZIPInputStream(rawIn) else rawIn
                    input.use { stream ->
                        FileOutputStream(tmp).use { output ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = stream.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloadedAcrossAll += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime > 120) {
                                    lastReportTime = now
                                    val pct = (downloadedAcrossAll.toFloat() / totalApproxBytes.toFloat())
                                        .coerceIn(0f, 0.99f)
                                    val mb = downloadedAcrossAll / (1024f * 1024f)
                                    onProgress(pct, "Downloading ${index + 1}/${files.size} (${String.format("%.0f", mb)} MB)")
                                }
                            }
                        }
                    }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Exception) {
                tmp.delete()
                throw e
            } finally {
                conn.disconnect()
            }
        }
        onProgress(1f, "Ready")
    }
}
