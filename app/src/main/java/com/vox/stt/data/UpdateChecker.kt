package com.vox.stt.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdate(
    val latestTag: String,
    val htmlUrl: String,
    val isNewer: Boolean
)

/**
 * Lightweight zero-dependency GitHub Releases update checker.
 */
object UpdateChecker {

    suspend fun checkLatest(currentVersion: String): Result<ReleaseUpdate> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(AppConfig.GITHUB_RELEASES_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Vox-STT/$currentVersion")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode}")
                }
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name").trim()
                val htmlUrl = json.optString("html_url").ifBlank { "${AppConfig.GITHUB_URL}/releases" }
                ReleaseUpdate(
                    latestTag = tag.ifBlank { currentVersion },
                    htmlUrl = htmlUrl,
                    isNewer = isNewerVersion(tag, currentVersion)
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun isNewerVersion(remoteTag: String, current: String): Boolean {
        val r = remoteTag.trimStart('v', 'V').split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.trimStart('v', 'V').split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }
}
