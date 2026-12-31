package com.vox.stt.data

import android.content.Context
import android.os.Build
import com.vox.stt.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Minimal zero-dependency Aptabase analytics client.
 * - Privacy-first: NEVER sends transcripts, audio, filenames, or personal identifiers.
 * - Silently no-ops when AppConfig.APTABASE_APP_KEY is blank or user disables analytics.
 */
class Analytics(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appVersion: String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
    }.getOrDefault("1.0.0")
    private val sessionId: String = UUID.randomUUID().toString()
    private val localeTag: String = Locale.getDefault().toLanguageTag()

    @Volatile
    var enabled: Boolean = BuildConfig.ANALYTICS_ENABLED_DEFAULT

    private val endpointUrl: String? = if (BuildConfig.ANALYTICS_AVAILABLE) {
        resolveEndpoint(AppConfig.APTABASE_APP_KEY)
    } else {
        null
    }

    fun track(eventName: String, props: Map<String, Any> = emptyMap()) {
        if (!BuildConfig.ANALYTICS_AVAILABLE) return
        val url = endpointUrl ?: return
        if (!enabled) return
        val appKey = AppConfig.APTABASE_APP_KEY
        if (appKey.isBlank()) return

        scope.launch {
            runCatching {
                val payload = JSONObject().apply {
                    put("timestamp", isoNow())
                    put("sessionId", sessionId)
                    put("eventName", eventName)
                    put("systemProps", JSONObject().apply {
                        put("isDebug", false)
                        put("osName", "Android")
                        put("osVersion", Build.VERSION.RELEASE ?: "")
                        put("locale", localeTag)
                        put("appVersion", appVersion)
                        put("sdkVersion", "yaz-aptabase/1.0")
                    })
                    if (props.isNotEmpty()) {
                        put("props", JSONObject().apply {
                            props.forEach { (k, v) -> put(k, v) }
                        })
                    }
                }.toString()

                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("App-Key", appKey)
                }
                try {
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode // trigger send
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    private fun resolveEndpoint(appKey: String): String? {
        if (appKey.isBlank()) return null
        val parts = appKey.split("-")
        if (parts.size < 3) return null
        return when (parts[1].uppercase(Locale.US)) {
            "EU" -> "https://eu.aptabase.com/api/v0/event"
            "US" -> "https://us.aptabase.com/api/v0/event"
            else -> null
        }
    }

    private fun isoNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}
