package com.vox.stt.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.ScrollingMovementMethod
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.vox.stt.MainActivity
import com.vox.stt.R
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.LocalStore
import com.vox.stt.data.ModelArch
import com.vox.stt.data.ModelCatalog
import com.vox.stt.data.ModelManager
import com.vox.stt.engine.CloudSpeechEngine
import com.vox.stt.engine.LiveSpeechEngine
import com.vox.stt.engine.SmartTextFormatter
import com.vox.stt.engine.TinyAsrEngine
import com.vox.stt.engine.WhisperEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Telegram-inspired Floating Voice Overlay with Material You Dynamic Colors.
 *
 * Reliability fixes:
 * - Cancels any in-flight hide animation when SHOW arrives so the bubble never vanishes mid-flicker.
 * - Verifies isAttachedToWindow before assuming the bubble is visible.
 * - Automatically docks the expanded dictation bar right above the visible soft keyboard.
 *
 * UX upgrades:
 * - Sleek circular floating mic bubble with spring snap-to-edge physics.
 * - Hold-to-Talk with slide-to-cancel + live partial words + live equalizer bars (just like Telegram).
 * - Crisp custom vector icons everywhere (Close, Undo, Pause/Mic, Send arrow).
 * - Full TinyASR offline streaming support alongside Live, Whisper, Gemini, and Groq.
 */
class VoxOverlayService : Service() {

    companion object {
        const val ACTION_SHOW_BUBBLE = "com.vox.stt.overlay.SHOW_BUBBLE"
        const val ACTION_SHOW_ALWAYS = "com.vox.stt.overlay.SHOW_ALWAYS"
        const val ACTION_HIDE_IF_COLLAPSED = "com.vox.stt.overlay.HIDE_IF_COLLAPSED"
        const val ACTION_HIDE_ALL = "com.vox.stt.overlay.HIDE_ALL"

        private const val CHANNEL_ID = "vox_overlay_channel"
        private const val NOTIF_ID = 4041
        private const val PREF_EDGE_RIGHT = "overlay_edge_right"
        private const val PREF_EDGE_Y_RATIO = "overlay_edge_y_ratio"

        @Volatile
        var isBubbleShowing: Boolean = false
            private set

        @Volatile
        var isPinnedAlways: Boolean = false
            private set
    }

    private data class Palette(
        val cardBg: Int,
        val cardBorder: Int,
        val innerBg: Int,
        val onSurface: Int,
        val onSurfaceVariant: Int,
        val chipBg: Int,
        val primary: Int,
        val onPrimary: Int,
        val primaryContainer: Int,
        val onPrimaryContainer: Int,
        val error: Int,
        val errorContainer: Int,
        val onErrorContainer: Int
    )

    private fun resolvePalette(): Palette {
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        // Nothing OS × Telegram matte OLED palette (zero glossy glass, razor-sharp contrast)
        return if (isDark) {
            Palette(
                cardBg = Color.parseColor("#0E0E0E"),
                cardBorder = Color.parseColor("#2A2A2A"),
                innerBg = Color.parseColor("#181818"),
                onSurface = Color.WHITE,
                onSurfaceVariant = Color.parseColor("#8A8A8E"),
                chipBg = Color.parseColor("#222222"),
                primary = Color.WHITE,
                onPrimary = Color.BLACK,
                primaryContainer = Color.parseColor("#242424"),
                onPrimaryContainer = Color.WHITE,
                error = Color.parseColor("#D71921"),
                errorContainer = Color.parseColor("#3A1214"),
                onErrorContainer = Color.parseColor("#FFB4B8")
            )
        } else {
            Palette(
                cardBg = Color.WHITE,
                cardBorder = Color.parseColor("#E0E0E4"),
                innerBg = Color.parseColor("#F3F3F5"),
                onSurface = Color.BLACK,
                onSurfaceVariant = Color.parseColor("#6B6B70"),
                chipBg = Color.parseColor("#EBEBEF"),
                primary = Color.BLACK,
                onPrimary = Color.WHITE,
                primaryContainer = Color.parseColor("#E5E5E7"),
                onPrimaryContainer = Color.BLACK,
                error = Color.parseColor("#D71921"),
                errorContainer = Color.parseColor("#FFE5E6"),
                onErrorContainer = Color.parseColor("#8B0E14")
            )
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var store: LocalStore
    private lateinit var modelManager: ModelManager
    private lateinit var liveEngine: LiveSpeechEngine
    private val audioEngine = AudioEngine()
    private val whisperEngine = WhisperEngine()
    private val tinyAsrEngine = TinyAsrEngine()
    private val cloudEngine = CloudSpeechEngine()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private var edgeBubbleView: FrameLayout? = null
    private var edgeBubbleParams: WindowManager.LayoutParams? = null
    private var edgePillView: FrameLayout? = null
    private val trackedBubbleViews = LinkedHashSet<View>()
    private var isHidingEdge = false

    private var sheetView: View? = null
    private var holdPillView: View? = null

    private var isExpanded = false
    private var isHoldToTalk = false
    private var isCancelHover = false
    private var isListening = false
    private var isDecodingOffline = false
    private var isTinyAsrSessionActive = false
    private var insertAfterOfflineDecode = false
    private var engineMode = "live" // "live", "gemini", "groq", "whisper"
    private var langCode = "fa"

    private val segments = ArrayList<String>()
    private var tinyCommittedText = ""
    private var currentPartial = ""
    private var listenStartMs = 0L
    private var palette: Palette? = null

    private var offlinePhraseChannel: Channel<FloatArray>? = null
    private var offlineConsumerJob: Job? = null
    private var offlinePreviewJob: Job? = null

    // Sheet sub-views
    private var statusDotView: View? = null
    private var timerTextView: TextView? = null
    private var enginePill: TextView? = null
    private var langPill: TextView? = null
    private var transcriptTextView: TextView? = null
    private var waveView: TelegramWaveBarsView? = null
    private var micToggleBtn: FrameLayout? = null
    private var micToggleGlyph: VectorGlyphView? = null
    private var insertBtn: LinearLayout? = null
    private var insertBtnText: TextView? = null

    // Hold-to-talk sub-views
    private var holdPillContainer: LinearLayout? = null
    private var holdHintText: TextView? = null
    private var holdTranscriptText: TextView? = null
    private var holdWaveView: TelegramWaveBarsView? = null

    private val timerTick = object : Runnable {
        override fun run() {
            if (!isListening) return
            val sec = ((SystemClock.elapsedRealtime() - listenStartMs) / 1000L).coerceAtLeast(0L)
            timerTextView?.text = String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
            // Subtle breathing pulse on status dot
            val pulse = if ((SystemClock.elapsedRealtime() / 450L) % 2L == 0L) 1f else 0.35f
            statusDotView?.animate()?.alpha(pulse)?.setDuration(350)?.start()
            handler.postDelayed(this, 350L)
        }
    }

    private val ampPoll = object : Runnable {
        override fun run() {
            if (!isListening || engineMode == "live") return
            val a = audioEngine.latestAmplitude
            waveView?.pushAmplitude(a)
            holdWaveView?.pushAmplitude(a)
            handler.postDelayed(this, 33L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        store = LocalStore(this)
        modelManager = ModelManager(this)
        liveEngine = LiveSpeechEngine(this)
        syncSettings()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_SHOW_ALWAYS -> {
                isPinnedAlways = true
                promoteToForeground()
                if (!isExpanded) showEdgeBubble()
            }
            ACTION_SHOW_BUBBLE -> {
                isPinnedAlways = false
                promoteToForeground()
                if (!isExpanded) showEdgeBubble()
            }
            ACTION_HIDE_IF_COLLAPSED -> {
                if (!isExpanded && !isHoldToTalk && !isPinnedAlways) {
                    hideEdgeBubbleAnimated()
                }
            }
            ACTION_HIDE_ALL -> {
                isPinnedAlways = false
                stopListening(autoInsert = false)
                removeSheet()
                removeHoldPill()
                removeEdgeBubbleImmediate()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                promoteToForeground()
                if (!isExpanded) showEdgeBubble()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isBubbleShowing = false
        stopListening(autoInsert = false)
        removeSheet()
        removeHoldPill()
        removeEdgeBubbleImmediate()
        liveEngine.destroy()
        scope.launch {
            whisperEngine.release()
            tinyAsrEngine.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun syncSettings() {
        val s = store.loadSettings()
        engineMode = s.engineMode
        langCode = s.languageCode.ifEmpty { "fa" }
    }

    private fun engineDisplayLabel(mode: String): String = when (mode) {
        "live" -> "Live"
        "gemini" -> "Gemini"
        "groq" -> "Groq"
        else -> ModelCatalog.byId(store.loadSettings().selectedModelId).shortName
    }

    private fun cycleOverlayEngine(): String {
        val s = store.loadSettings()
        val available = buildList {
            add("live")
            if (s.geminiApiKey.isNotBlank()) add("gemini")
            if (s.groqApiKey.isNotBlank()) add("groq")
            add("whisper")
        }
        val idx = available.indexOf(engineMode)
        val next = available[(idx + 1) % available.size]
        engineMode = next
        store.saveSettings(s.copy(engineMode = next))
        return next
    }

    private fun prefs() = getSharedPreferences("vox_prefs", Context.MODE_PRIVATE)

    private fun buildCommittedText(): String {
        if (isTinyAsrSessionActive || tinyCommittedText.isNotEmpty()) {
            return tinyCommittedText
        }
        val sb = StringBuilder()
        for (seg in segments) {
            if (seg == "\n" || seg == "\n\n") {
                sb.append(seg)
            } else {
                if (sb.isNotEmpty() && !sb.endsWith("\n") && !seg.startsWith("\n")) {
                    sb.append(' ')
                }
                sb.append(seg)
            }
        }
        return sb.toString()
    }

    private fun fullText(): String {
        val committed = buildCommittedText()
        val partial = currentPartial.trim()
        return when {
            partial.isEmpty() -> committed
            committed.isEmpty() -> partial
            committed.endsWith("\n") -> "$committed$partial"
            else -> "$committed $partial"
        }
    }

    private var lastRenderedText: String = ""

    private fun refreshTranscriptUi() {
        val p = palette ?: resolvePalette()
        val committed = buildCommittedText()
        val partial = currentPartial.trim()
        val combinedKey = "$committed\u0000$partial"
        if (combinedKey == lastRenderedText) return
        lastRenderedText = combinedKey

        val styled = SpannableStringBuilder()
        if (committed.isNotEmpty()) {
            styled.append(committed)
            styled.setSpan(
                ForegroundColorSpan(p.onSurface),
                0,
                committed.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (partial.isNotEmpty()) {
            if (styled.isNotEmpty() && !styled.endsWith("\n")) styled.append(' ')
            val start = styled.length
            styled.append(partial)
            styled.setSpan(
                ForegroundColorSpan(p.onSurfaceVariant),
                start,
                styled.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        transcriptTextView?.let { tv ->
            tv.text = styled
            tv.post {
                val layout = tv.layout ?: return@post
                val scrollAmount = layout.getLineTop(tv.lineCount) - tv.height
                tv.scrollTo(0, max(0, scrollAmount))
            }
        }
        holdTranscriptText?.let { tv ->
            tv.text = styled
            tv.post {
                val layout = tv.layout ?: return@post
                val scrollAmount = layout.getLineTop(tv.lineCount) - tv.height
                tv.scrollTo(0, max(0, scrollAmount))
            }
        }
    }

    private fun promoteToForeground() {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Yaz")
            .setContentText("Tap floating mic to dictate anywhere")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Yaz",
            NotificationManager.IMPORTANCE_MIN
        ).apply { setShowBadge(false) }
        nm.createNotificationChannel(ch)
    }

    // ==================== TELEGRAM-STYLE FLOATING MIC BUBBLE ====================

    private fun showEdgeBubble() {
        val existing = edgeBubbleView
        if (existing != null && existing.isAttachedToWindow && trackedBubbleViews.size == 1) {
            // Cancel any in-flight hide animation so rapid focus flicker never drops the bubble!
            if (isHidingEdge) {
                isHidingEdge = false
                existing.animate().cancel()
                existing.animate()
                    .alpha(0.96f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()
            }
            isBubbleShowing = true
            return
        }
        // Always purge any stale/detached/duplicate bubble windows before adding a new one!
        removeEdgeBubbleImmediate()

        val p = resolvePalette().also { palette = it }
        val dm = resources.displayMetrics
        val dp = dm.density
        fun Int.dp() = (this * dp).toInt()

        val onRight = prefs().getBoolean(PREF_EDGE_RIGHT, true)
        val savedYRatio = prefs().getFloat(PREF_EDGE_Y_RATIO, 0.44f).coerceIn(0.18f, 0.68f)

        val touchW = 60.dp()
        val touchH = 60.dp()
        val bubbleSize = 48.dp()

        val container = FrameLayout(this).apply {
            alpha = 0f
            scaleX = 0.72f
            scaleY = 0.72f
            translationX = if (onRight) 28f * dp else -28f * dp
        }

        val circle = FrameLayout(this).apply {
            elevation = 8f * dp
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(p.cardBg)
                setStroke((1.2f * dp).toInt().coerceAtLeast(1), p.cardBorder)
            }
            layoutParams = FrameLayout.LayoutParams(bubbleSize, bubbleSize).apply {
                gravity = Gravity.CENTER
            }
        }

        // Minimal Nothing-style 5-bar crisp monochrome audio emblem
        val orbGlyph = LiquidWaveGlyphView(this, p.onSurface).apply {
            layoutParams = FrameLayout.LayoutParams(24.dp(), 24.dp()).apply {
                gravity = Gravity.CENTER
            }
        }
        circle.addView(orbGlyph)
        container.addView(circle)

        val edgeMargin = 8.dp()
        val params = WindowManager.LayoutParams(
            touchW,
            touchH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (onRight) dm.widthPixels - touchW - edgeMargin else edgeMargin
            y = (dm.heightPixels * savedYRatio).toInt()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val cancelDistPx = 92.dp().toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        var longPressTriggered = false

        val longPressRunnable = Runnable {
            if (!dragged && !isExpanded) {
                longPressTriggered = true
                isCancelHover = false
                container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                circle.animate().scaleX(1.22f).scaleY(1.22f).setDuration(140)
                    .setInterpolator(OvershootInterpolator(1.5f)).start()
                startHoldToTalk()
            }
        }

        container.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    longPressTriggered = false
                    isCancelHover = false
                    circle.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                    v.animate().alpha(1f).setDuration(80).start()
                    handler.postDelayed(longPressRunnable, 290L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val rawDx = event.rawX - downRawX
                    val rawDy = event.rawY - downRawY
                    if (longPressTriggered) {
                        // Slide away from docked edge to cancel (Telegram voice note gesture!)
                        val dockedRight = prefs().getBoolean(PREF_EDGE_RIGHT, true)
                        val slideTowardCenter = if (dockedRight) -rawDx else rawDx
                        val shouldCancel = slideTowardCenter > cancelDistPx
                        if (shouldCancel != isCancelHover) {
                            isCancelHover = shouldCancel
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            updateHoldCancelVisual(shouldCancel, circle, orbGlyph)
                        }
                        return@setOnTouchListener true
                    }
                    val dx = rawDx.toInt()
                    val dy = rawDy.toInt()
                    if (!dragged && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragged = true
                        handler.removeCallbacks(longPressRunnable)
                        circle.animate().scaleX(1.08f).scaleY(1.08f).setDuration(90).start()
                    }
                    if (dragged) {
                        params.x = (startX + dx).coerceIn(0, dm.widthPixels - touchW)
                        params.y = (startY + dy).coerceIn(72.dp(), (dm.heightPixels * 0.72f).toInt())
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    circle.animate().scaleX(1f).scaleY(1f).setDuration(150)
                        .setInterpolator(OvershootInterpolator(1.2f)).start()
                    v.animate().alpha(0.96f).setDuration(140).start()
                    if (longPressTriggered) {
                        val cancelled = isCancelHover
                        isCancelHover = false
                        updateHoldCancelVisual(false, circle, orbGlyph)
                        finishHoldToTalk(cancelled = cancelled)
                    } else if (!dragged) {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        showBottomSheet()
                    } else {
                        val snapRight = params.x + touchW / 2 >= dm.widthPixels / 2
                        val targetX = if (snapRight) dm.widthPixels - touchW - edgeMargin else edgeMargin
                        val yRatio = (params.y.toFloat() / dm.heightPixels.toFloat()).coerceIn(0.18f, 0.70f)
                        prefs().edit()
                            .putBoolean(PREF_EDGE_RIGHT, snapRight)
                            .putFloat(PREF_EDGE_Y_RATIO, yRatio)
                            .apply()

                        ValueAnimator.ofInt(params.x, targetX).apply {
                            duration = 260
                            interpolator = OvershootInterpolator(1.1f)
                            addUpdateListener { anim ->
                                params.x = anim.animatedValue as Int
                                if (edgeBubbleView != null) {
                                    runCatching { windowManager.updateViewLayout(container, params) }
                                }
                            }
                            start()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(container, params)
            trackedBubbleViews.add(container)
            edgeBubbleView = container
            edgeBubbleParams = params
            edgePillView = circle
            isHidingEdge = false
            isBubbleShowing = true
            container.animate()
                .alpha(0.96f)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .setDuration(240)
                .setInterpolator(OvershootInterpolator(1.25f))
                .start()
        } catch (_: Exception) {
            isBubbleShowing = false
        }
    }

    private fun updateHoldCancelVisual(cancelled: Boolean, circle: FrameLayout, glyph: LiquidWaveGlyphView) {
        val p = palette ?: resolvePalette()
        val dp = resources.displayMetrics.density
        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (cancelled) p.error else p.cardBg)
            setStroke((1.2f * dp).toInt().coerceAtLeast(1), if (cancelled) p.error else p.cardBorder)
        }
        glyph.setCancelMode(cancelled)
        holdHintText?.text = if (cancelled) "Release to cancel" else "◀ Slide to cancel"
        holdHintText?.setTextColor(if (cancelled) p.error else p.onSurfaceVariant)
    }

    private fun hideEdgeBubbleAnimated() {
        val view = edgeBubbleView
        if (view == null) {
            // Still sweep any orphaned bubble views just in case
            removeEdgeBubbleImmediate()
            if (!isExpanded && !isHoldToTalk && !isPinnedAlways) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return
        }
        if (isHidingEdge) return
        isHidingEdge = true
        isBubbleShowing = false
        val dp = resources.displayMetrics.density
        val onRight = prefs().getBoolean(PREF_EDGE_RIGHT, true)
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .scaleX(0.75f)
            .scaleY(0.75f)
            .translationX(if (onRight) 36f * dp else -36f * dp)
            .setDuration(140)
            .withEndAction {
                if (isHidingEdge) {
                    removeEdgeBubbleImmediate()
                    if (!isExpanded && !isHoldToTalk && !isPinnedAlways) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
            .start()
    }

    private fun removeEdgeBubbleImmediate() {
        edgeBubbleView?.animate()?.cancel()
        val toRemove = ArrayList(trackedBubbleViews)
        trackedBubbleViews.clear()
        edgeBubbleView?.let { if (!toRemove.contains(it)) toRemove.add(it) }
        for (v in toRemove) {
            v.animate().cancel()
            runCatching { windowManager.removeViewImmediate(v) }
        }
        edgeBubbleView = null
        edgeBubbleParams = null
        edgePillView = null
        isHidingEdge = false
        if (!isExpanded) isBubbleShowing = false
    }

    // ==================== TELEGRAM-STYLE FLOATING DICTATION BAR ====================

    private fun showBottomSheet() {
        if (isExpanded) return
        syncSettings()
        removeEdgeBubbleImmediate()
        isExpanded = true
        segments.clear()
        tinyCommittedText = ""
        currentPartial = ""
        lastRenderedText = ""

        val p = resolvePalette().also { palette = it }
        val dm = resources.displayMetrics
        val dp = dm.density
        fun Int.dp() = (this * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
            translationY = 26f * dp
            elevation = 18f * dp
            setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * dp
                setColor(Color.parseColor("#0A0A0A"))
                setStroke((1f * dp).toInt().coerceAtLeast(1), Color.parseColor("#262626"))
            }
        }

        // Top row: red dot + monospace timer   |   single hairline Engine · Lang capsule
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val statusGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDotView = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(p.error)
            }
            layoutParams = LinearLayout.LayoutParams(7.dp(), 7.dp()).apply {
                marginEnd = 8.dp()
            }
        }
        timerTextView = TextView(this).apply {
            text = "00:00"
            setTextColor(p.onSurface)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            letterSpacing = 0.08f
        }
        statusGroup.addView(statusDotView)
        statusGroup.addView(timerTextView)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val combinedPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * dp
                setColor(Color.parseColor("#161616"))
                setStroke((1f * dp).toInt().coerceAtLeast(1), Color.parseColor("#2B2B2B"))
            }
        }

        enginePill = TextView(this).apply {
            text = engineDisplayLabel(engineMode)
            setTextColor(p.onSurface)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(11.dp(), 5.dp(), 9.dp(), 5.dp())
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                stopListening(autoInsert = false)
                val next = cycleOverlayEngine()
                text = engineDisplayLabel(next)
                startListening()
            }
        }
        val pillSep = View(this).apply {
            setBackgroundColor(Color.parseColor("#2B2B2B"))
            layoutParams = LinearLayout.LayoutParams((1f * dp).toInt().coerceAtLeast(1), 14.dp())
        }
        langPill = TextView(this).apply {
            text = langShortCode(langCode)
            setTextColor(p.onSurfaceVariant)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(9.dp(), 5.dp(), 11.dp(), 5.dp())
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                stopListening(autoInsert = false)
                langCode = when (langCode) {
                    "fa" -> "en"
                    "en" -> ""
                    else -> "fa"
                }
                val cur = store.loadSettings()
                store.saveSettings(cur.copy(languageCode = langCode))
                text = langShortCode(langCode)
                startListening()
            }
        }
        combinedPill.addView(enginePill)
        combinedPill.addView(pillSep)
        combinedPill.addView(langPill)

        header.addView(statusGroup)
        header.addView(spacer)
        header.addView(combinedPill)
        root.addView(header)

        // Open matte canvas (zero nested box clutter!) + Nothing dot-matrix equalizer
        val transcriptCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 14.dp()
                bottomMargin = 10.dp()
            }
        }

        transcriptTextView = TextView(this).apply {
            text = ""
            hint = "Speak naturally…"
            setHintTextColor(p.onSurfaceVariant)
            setTextColor(p.onSurface)
            textSize = 17f
            setLineSpacing(5f * dp, 1.0f)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            // Fixed 3-line viewport eliminates ALL vertical layout shift while TinyASR streams!
            setLines(3)
            movementMethod = ScrollingMovementMethod()
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                84.dp()
            )
        }
        transcriptCard.addView(transcriptTextView)

        waveView = TelegramWaveBarsView(this, p.primary, barCount = 34).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                24.dp()
            ).apply {
                topMargin = 8.dp()
            }
        }
        transcriptCard.addView(waveView)
        root.addView(transcriptCard)

        // Subtle hairline divider between transcript canvas and action bar
        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#1F1F1F"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (1f * dp).toInt().coerceAtLeast(1)
            ).apply {
                bottomMargin = 12.dp()
            }
        }
        root.addView(divider)

        // Calm Nothing × Telegram action bar: bare Close / Undo  |  Stop circle  |  crisp white Insert pill
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                42.dp()
            )
        }

        val closeBtn = makeCircleIconBtn(
            glyph = VectorGlyphView.Glyph.CLOSE,
            bg = Color.TRANSPARENT,
            fg = p.onSurfaceVariant,
            sizePx = 40.dp(),
            iconPx = 19.dp()
        ).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                collapseToEdge()
            }
        }

        val undoBtn = makeCircleIconBtn(
            glyph = VectorGlyphView.Glyph.UNDO,
            bg = Color.TRANSPARENT,
            fg = p.onSurfaceVariant,
            sizePx = 40.dp(),
            iconPx = 20.dp()
        ).apply {
            layoutParams = LinearLayout.LayoutParams(40.dp(), 40.dp()).apply {
                marginStart = 4.dp()
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (currentPartial.isNotEmpty()) {
                    currentPartial = ""
                } else if (tinyCommittedText.isNotEmpty()) {
                    val trimmed = tinyCommittedText.trimEnd()
                    val lastSpace = trimmed.lastIndexOf(' ')
                    tinyCommittedText = if (lastSpace > 0) trimmed.substring(0, lastSpace) else ""
                } else if (segments.isNotEmpty()) {
                    segments.removeAt(segments.lastIndex)
                }
                refreshTranscriptUi()
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                segments.clear()
                tinyCommittedText = ""
                currentPartial = ""
                refreshTranscriptUi()
                Toast.makeText(this@VoxOverlayService, "Cleared", Toast.LENGTH_SHORT).show()
                true
            }
        }

        val glyph = VectorGlyphView(this, VectorGlyphView.Glyph.STOP, p.onErrorContainer).apply {
            layoutParams = FrameLayout.LayoutParams(18.dp(), 18.dp()).apply {
                gravity = Gravity.CENTER
            }
        }
        micToggleGlyph = glyph
        micToggleBtn = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * dp
                setColor(p.errorContainer)
            }
            layoutParams = LinearLayout.LayoutParams(52.dp(), 44.dp()).apply {
                marginStart = 8.dp()
                marginEnd = 8.dp()
            }
            addView(glyph)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                if (isListening) {
                    stopListening(autoInsert = false)
                } else if (!isDecodingOffline) {
                    startListening()
                }
            }
        }

        insertBtnText = TextView(this).apply {
            text = "Insert"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.onPrimary)
        }
        val sendIcon = VectorGlyphView(this, VectorGlyphView.Glyph.SEND, p.onPrimary).apply {
            layoutParams = LinearLayout.LayoutParams(18.dp(), 18.dp()).apply {
                marginStart = 6.dp()
            }
        }
        insertBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * dp
                setColor(p.primary)
            }
            layoutParams = LinearLayout.LayoutParams(0, 44.dp(), 1f)
            addView(insertBtnText)
            addView(sendIcon)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                handleInsertClick()
            }
        }

        actions.addView(closeBtn)
        actions.addView(undoBtn)
        actions.addView(micToggleBtn)
        actions.addView(insertBtn)
        root.addView(actions)

        // Dock precisely right above the visible soft keyboard!
        val kbHeight = VoxAccessibilityService.currentKeyboardHeightPx()
        val bottomOffset = if (kbHeight > 120) kbHeight + 10.dp() else 36.dp()
        val sheetWidth = dm.widthPixels - 20.dp()

        val params = WindowManager.LayoutParams(
            sheetWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = bottomOffset
        }

        try {
            windowManager.addView(root, params)
            sheetView = root
            root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
            startListening()
        } catch (_: Exception) {
            isExpanded = false
            showEdgeBubble()
        }
    }

    private fun collapseToEdge() {
        insertAfterOfflineDecode = false
        stopListening(autoInsert = false)
        removeSheet()
        isExpanded = false
        if (isPinnedAlways || VoxAccessibilityService.isInputActiveNow) {
            showEdgeBubble()
        }
    }

    private fun removeSheet() {
        handler.removeCallbacks(timerTick)
        handler.removeCallbacks(ampPoll)
        waveView?.stopAnimation()
        sheetView?.let { runCatching { windowManager.removeView(it) } }
        sheetView = null
        statusDotView = null
        timerTextView = null
        enginePill = null
        langPill = null
        transcriptTextView = null
        waveView = null
        micToggleBtn = null
        micToggleGlyph = null
        insertBtn = null
        insertBtnText = null
    }

    // ==================== TELEGRAM HOLD-TO-TALK MODE ====================

    private fun startHoldToTalk() {
        if (isHoldToTalk || isExpanded) return
        syncSettings()
        isHoldToTalk = true
        segments.clear()
        tinyCommittedText = ""
        currentPartial = ""
        lastRenderedText = ""

        val p = resolvePalette().also { palette = it }
        val dm = resources.displayMetrics
        val dp = dm.density
        fun Int.dp() = (this * dp).toInt()
        val onRight = prefs().getBoolean(PREF_EDGE_RIGHT, true)

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            scaleX = 0.88f
            scaleY = 0.88f
            translationX = if (onRight) 20f * dp else -20f * dp
            elevation = 14f * dp
            setPadding(14.dp(), 10.dp(), 14.dp(), 10.dp())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * dp
                setColor(p.cardBg)
                setStroke((1f * dp).toInt().coerceAtLeast(1), p.cardBorder)
            }
        }
        holdPillContainer = pill

        val hintRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val recBadge = TextView(this).apply {
            text = "● REC"
            setTextColor(p.error)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        val sp = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        holdHintText = TextView(this).apply {
            text = if (onRight) "◀ Slide to cancel" else "Slide to cancel ▶"
            setTextColor(p.onSurfaceVariant)
            textSize = 11f
        }
        hintRow.addView(recBadge)
        hintRow.addView(sp)
        hintRow.addView(holdHintText)
        pill.addView(hintRow)

        holdTranscriptText = TextView(this).apply {
            text = ""
            hint = "Listening…"
            setHintTextColor(p.onSurfaceVariant)
            setTextColor(p.onSurface)
            textSize = 15.5f
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLines(2)
            movementMethod = ScrollingMovementMethod()
            isVerticalScrollBarEnabled = false
            setPadding(0, 6.dp(), 0, 4.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                56.dp()
            )
        }
        pill.addView(holdTranscriptText)

        holdWaveView = TelegramWaveBarsView(this, p.primary, barCount = 26).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                20.dp()
            )
        }
        pill.addView(holdWaveView)

        val pillW = min(dm.widthPixels - 82.dp(), 280.dp())
        val params = WindowManager.LayoutParams(
            pillW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (onRight) dm.widthPixels - pillW - 72.dp() else 72.dp()
            y = (edgeBubbleParams?.y ?: (dm.heightPixels * 0.44f).toInt()) - 14.dp()
        }

        try {
            windowManager.addView(pill, params)
            holdPillView = pill
            pill.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .setDuration(180)
                .setInterpolator(OvershootInterpolator(1.15f))
                .start()
            holdWaveView?.startAnimation()
            startListening()
        } catch (_: Exception) {
            isHoldToTalk = false
        }
    }

    private fun finishHoldToTalk(cancelled: Boolean) {
        if (!isHoldToTalk) return
        isHoldToTalk = false
        if (cancelled) {
            stopListening(autoInsert = false)
            removeHoldPill()
            Toast.makeText(this, "Cancelled", Toast.LENGTH_SHORT).show()
            return
        }
        if (engineMode != "live" && isListening) {
            removeHoldPill()
            stopListening(autoInsert = true)
            return
        }
        if (currentPartial.isNotEmpty()) {
            val formatted = SmartTextFormatter.formatSegment(currentPartial, langCode)
            if (formatted.isNotEmpty()) segments.add(formatted)
            currentPartial = ""
        }
        val text = fullText().trim()
        stopListening(autoInsert = false)
        removeHoldPill()
        if (text.isNotEmpty()) {
            insertTextCleanly(text)
        }
    }

    private fun removeHoldPill() {
        holdWaveView?.stopAnimation()
        holdPillView?.let { runCatching { windowManager.removeView(it) } }
        holdPillView = null
        holdPillContainer = null
        holdHintText = null
        holdTranscriptText = null
        holdWaveView = null
    }

    // ==================== INSERT & SPEECH ENGINES ====================

    private fun handleInsertClick() {
        if (engineMode != "live" && isListening) {
            stopListening(autoInsert = true)
            return
        }
        if (isDecodingOffline) {
            insertAfterOfflineDecode = true
            return
        }

        if (currentPartial.isNotEmpty()) {
            val formatted = SmartTextFormatter.formatSegment(currentPartial, langCode)
            if (formatted.isNotEmpty()) segments.add(formatted)
            currentPartial = ""
        }
        val text = fullText().trim()
        stopListening(autoInsert = false)

        if (text.isEmpty()) {
            collapseToEdge()
            return
        }
        insertTextCleanly(text)
        collapseToEdge()
    }

    private fun insertTextCleanly(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Yaz", text))

        val inserted = VoxAccessibilityService.insertTextIntoFocusedField(text)
        if (!inserted) {
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            transcriptTextView?.hint = "Microphone permission required"
            return
        }

        listenStartMs = SystemClock.elapsedRealtime()
        timerTextView?.text = "00:00"
        handler.removeCallbacks(timerTick)
        handler.removeCallbacks(ampPoll)

        if (engineMode == "live" && liveEngine.isAvailable) {
            isTinyAsrSessionActive = false
            isListening = true
            updateMicVisuals()
            waveView?.startAnimation()
            holdWaveView?.startAnimation()
            handler.post(timerTick)

            liveEngine.start(langCode, object : LiveSpeechEngine.Callback {
                override fun onReady() {
                    transcriptTextView?.hint = "Speak naturally…"
                }

                override fun onRms(normalizedAmplitude: Float) {
                    waveView?.pushAmplitude(normalizedAmplitude)
                    holdWaveView?.pushAmplitude(normalizedAmplitude)
                }

                override fun onPartial(text: String) {
                    currentPartial = text
                    refreshTranscriptUi()
                }

                override fun onFinalSegment(text: String) {
                    currentPartial = ""
                    val formatted = SmartTextFormatter.formatSegment(text, langCode)
                    if (formatted.isNotEmpty()) segments.add(formatted)
                    refreshTranscriptUi()
                }

                override fun onError(message: String, fatal: Boolean) {
                    if (fatal) {
                        isListening = false
                        handler.removeCallbacks(timerTick)
                        waveView?.stopAnimation()
                        holdWaveView?.stopAnimation()
                        updateMicVisuals()
                        transcriptTextView?.hint = message
                    }
                }

                override fun onStopped() {
                    isListening = false
                    handler.removeCallbacks(timerTick)
                    waveView?.stopAnimation()
                    holdWaveView?.stopAnimation()
                    updateMicVisuals()
                }
            })
        } else if (engineMode == "gemini" || engineMode == "groq") {
            isTinyAsrSessionActive = false
            val settings = store.loadSettings()
            val hasKey = if (engineMode == "gemini") settings.geminiApiKey.isNotBlank() else settings.groqApiKey.isNotBlank()
            if (!hasKey) {
                transcriptTextView?.hint = "Add ${engineDisplayLabel(engineMode)} API key in Vox Settings"
                return
            }
            if (!audioEngine.start(enablePhraseStreaming = false, onPhraseReady = null)) {
                transcriptTextView?.hint = "Microphone unavailable"
                return
            }
            isListening = true
            updateMicVisuals()
            waveView?.startAnimation()
            holdWaveView?.startAnimation()
            handler.post(timerTick)
            handler.post(ampPoll)
            transcriptTextView?.hint = "Listening (${engineDisplayLabel(engineMode)})…"
        } else {
            val settings = store.loadSettings()
            val spec = ModelCatalog.byId(settings.selectedModelId)
            val paths = modelManager.resolve(spec)
            if (paths == null) {
                transcriptTextView?.hint = "Download ${spec.shortName} in Vox Settings"
                return
            }

            if (spec.arch == ModelArch.TINYASR) {
                startTinyAsrOverlay(paths, settings.numThreads)
                return
            }

            isTinyAsrSessionActive = false
            isListening = true
            updateMicVisuals()
            waveView?.startAnimation()
            holdWaveView?.startAnimation()
            handler.post(timerTick)
            transcriptTextView?.hint = "Listening (${spec.shortName})…"

            val channel = Channel<FloatArray>(Channel.UNLIMITED)
            offlinePhraseChannel = channel

            if (!audioEngine.start(enablePhraseStreaming = true, onPhraseReady = { chunk ->
                    channel.trySend(chunk)
                })
            ) {
                channel.close()
                offlinePhraseChannel = null
                isListening = false
                handler.removeCallbacks(timerTick)
                waveView?.stopAnimation()
                holdWaveView?.stopAnimation()
                updateMicVisuals()
                transcriptTextView?.hint = "Microphone unavailable"
                return
            }

            handler.post(ampPoll)

            offlineConsumerJob?.cancel()
            offlineConsumerJob = scope.launch {
                runCatching {
                    whisperEngine.loadModel(paths, langCode, settings.numThreads, settings.provider)
                }
                for (chunk in channel) {
                    val res = runCatching {
                        whisperEngine.transcribe(chunk, audioEngine, backgroundPriority = isListening)
                    }.getOrNull() ?: continue
                    val formatted = SmartTextFormatter.formatSegment(res.text, langCode)
                    if (formatted.isNotEmpty()) {
                        currentPartial = ""
                        segments.add(formatted)
                        refreshTranscriptUi()
                    }
                }
            }

            offlinePreviewJob?.cancel()
            if (spec.arch == ModelArch.NEMO_CTC || spec.id == "whisper-base") {
                offlinePreviewJob = scope.launch {
                    delay(750L)
                    var lastSampleCount = 0
                    while (isActive && isListening && engineMode == "whisper") {
                        val snap = audioEngine.snapshotCurrentPhrase()
                        if (snap.size >= AudioEngine.SAMPLE_RATE / 2 && snap.size != lastSampleCount) {
                            lastSampleCount = snap.size
                            val res = runCatching {
                                whisperEngine.transcribe(snap, audioEngine, backgroundPriority = true)
                            }.getOrNull()
                            val preview = res?.text?.trim().orEmpty()
                            if (preview.isNotEmpty() && isListening) {
                                currentPartial = preview
                                refreshTranscriptUi()
                            }
                        }
                        delay(650L)
                    }
                }
            }
        }
    }

    private fun startTinyAsrOverlay(paths: com.vox.stt.data.ResolvedModelPaths, numThreads: Int) {
        isTinyAsrSessionActive = true
        tinyCommittedText = ""
        currentPartial = ""
        isListening = true
        updateMicVisuals()
        waveView?.startAnimation()
        holdWaveView?.startAnimation()
        handler.post(timerTick)
        transcriptTextView?.hint = "Listening (${paths.spec.shortName})…"

        val channel = Channel<FloatArray>(Channel.UNLIMITED)
        offlinePhraseChannel = channel

        offlineConsumerJob?.cancel()
        offlineConsumerJob = scope.launch {
            try {
                tinyAsrEngine.loadModel(paths, numThreads)
                tinyAsrEngine.startSession(langCode, beam = 4)
            } catch (e: Exception) {
                isTinyAsrSessionActive = false
                isListening = false
                audioEngine.stop()
                channel.close()
                offlinePhraseChannel = null
                handler.removeCallbacks(timerTick)
                handler.removeCallbacks(ampPoll)
                waveView?.stopAnimation()
                holdWaveView?.stopAnimation()
                updateMicVisuals()
                transcriptTextView?.hint = e.message ?: "TinyASR failed"
                return@launch
            }

            val batch = ArrayList<FloatArray>(4)
            var batchSamples = 0
            for (chunk in channel) {
                batch.add(chunk)
                batchSamples += chunk.size
                if (batchSamples < AudioEngine.SAMPLE_RATE / 10) continue

                val merged = FloatArray(batchSamples)
                var pos = 0
                for (part in batch) {
                    System.arraycopy(part, 0, merged, pos, part.size)
                    pos += part.size
                }
                batch.clear()
                batchSamples = 0

                val update = runCatching { tinyAsrEngine.push(merged) }.getOrNull() ?: continue
                tinyCommittedText = update.committedText
                currentPartial = update.previewText
                refreshTranscriptUi()
            }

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

        if (!audioEngine.start(
                enablePhraseStreaming = false,
                onPhraseReady = null,
                onAudioChunk = { chunk -> channel.trySend(chunk) }
            )
        ) {
            isTinyAsrSessionActive = false
            channel.close()
            offlinePhraseChannel = null
            isListening = false
            handler.removeCallbacks(timerTick)
            waveView?.stopAnimation()
            holdWaveView?.stopAnimation()
            updateMicVisuals()
            transcriptTextView?.hint = "Microphone unavailable"
            return
        }
        handler.post(ampPoll)
    }

    private fun stopListening(autoInsert: Boolean) {
        handler.removeCallbacks(timerTick)
        handler.removeCallbacks(ampPoll)
        waveView?.stopAnimation()
        holdWaveView?.stopAnimation()
        if (!isListening) return

        if (engineMode == "live") {
            isListening = false
            liveEngine.stop()
            updateMicVisuals()
        } else if (engineMode == "gemini" || engineMode == "groq") {
            isListening = false
            val samples = audioEngine.stop()
            val mode = engineMode
            isDecodingOffline = true
            insertAfterOfflineDecode = autoInsert
            updateMicVisuals()
            transcriptTextView?.hint = "Transcribing (${engineDisplayLabel(mode)})…"

            scope.launch {
                try {
                    val settings = store.loadSettings()
                    val res = if (mode == "gemini") {
                        cloudEngine.transcribeWithGemini(samples, audioEngine, settings.geminiApiKey, langCode)
                    } else {
                        cloudEngine.transcribeWithGroq(samples, audioEngine, settings.groqApiKey, langCode)
                    }
                    if (res.text.isNotEmpty()) {
                        segments.add(res.text)
                        refreshTranscriptUi()
                    } else {
                        transcriptTextView?.hint = "No speech detected"
                    }
                } catch (e: Exception) {
                    transcriptTextView?.hint = e.message ?: "Cloud error"
                } finally {
                    isDecodingOffline = false
                    updateMicVisuals()
                    if (insertAfterOfflineDecode) {
                        insertAfterOfflineDecode = false
                        val text = fullText().trim()
                        if (text.isNotEmpty()) insertTextCleanly(text)
                        if (isExpanded) collapseToEdge()
                    }
                }
            }
        } else if (isTinyAsrSessionActive) {
            isListening = false
            audioEngine.stop()
            val channel = offlinePhraseChannel
            offlinePhraseChannel = null
            isDecodingOffline = true
            insertAfterOfflineDecode = autoInsert
            updateMicVisuals()
            transcriptTextView?.hint = "Finishing…"

            scope.launch {
                try {
                    channel?.close()
                    offlineConsumerJob?.join()
                    val update = tinyAsrEngine.finish()
                    tinyCommittedText = update.committedText
                    currentPartial = update.previewText
                    refreshTranscriptUi()
                } catch (_: Exception) {
                    runCatching { tinyAsrEngine.endSession() }
                    transcriptTextView?.hint = "Transcription failed"
                } finally {
                    isTinyAsrSessionActive = false
                    isDecodingOffline = false
                    updateMicVisuals()
                    if (insertAfterOfflineDecode) {
                        insertAfterOfflineDecode = false
                        val text = fullText().trim()
                        if (text.isNotEmpty()) insertTextCleanly(text)
                        if (isExpanded) collapseToEdge()
                    }
                }
            }
        } else {
            isListening = false
            offlinePreviewJob?.cancel()
            offlinePreviewJob = null
            val tailSamples = audioEngine.stop()
            val channel = offlinePhraseChannel
            offlinePhraseChannel = null

            isDecodingOffline = true
            insertAfterOfflineDecode = autoInsert
            updateMicVisuals()
            transcriptTextView?.hint = "Finishing…"

            scope.launch {
                try {
                    if (channel != null) {
                        if (tailSamples.size >= AudioEngine.SAMPLE_RATE / 5) {
                            channel.trySend(tailSamples)
                        }
                        channel.close()
                        offlineConsumerJob?.join()
                    } else if (tailSamples.size >= AudioEngine.SAMPLE_RATE / 5) {
                        val result = whisperEngine.transcribe(tailSamples, audioEngine, backgroundPriority = false)
                        val formatted = SmartTextFormatter.formatSegment(result.text, langCode)
                        if (formatted.isNotEmpty()) {
                            currentPartial = ""
                            segments.add(formatted)
                            refreshTranscriptUi()
                        }
                    }
                    if (currentPartial.isNotEmpty()) {
                        val formatted = SmartTextFormatter.formatSegment(currentPartial, langCode)
                        if (formatted.isNotEmpty()) segments.add(formatted)
                        currentPartial = ""
                        refreshTranscriptUi()
                    }
                } catch (_: Exception) {
                    transcriptTextView?.hint = "Transcription failed"
                } finally {
                    isDecodingOffline = false
                    updateMicVisuals()
                    if (insertAfterOfflineDecode) {
                        insertAfterOfflineDecode = false
                        val text = fullText().trim()
                        if (text.isNotEmpty()) {
                            insertTextCleanly(text)
                        }
                        if (isExpanded) collapseToEdge()
                    }
                }
            }
        }
    }

    private fun updateMicVisuals() {
        val p = palette ?: resolvePalette()
        val btn = micToggleBtn ?: return
        val bg = btn.background as? GradientDrawable ?: return
        val dotBg = statusDotView?.background as? GradientDrawable
        val dp = resources.displayMetrics.density

        when {
            isListening -> {
                micToggleGlyph?.setGlyph(VectorGlyphView.Glyph.STOP, p.onErrorContainer)
                bg.setColor(p.errorContainer)
                bg.cornerRadius = 15f * dp
                dotBg?.setColor(p.error)
                insertBtnText?.text = "Insert"
            }
            isDecodingOffline -> {
                micToggleGlyph?.setGlyph(VectorGlyphView.Glyph.MIC, p.onPrimaryContainer)
                bg.setColor(p.primaryContainer)
                bg.cornerRadius = 22f * dp
                dotBg?.setColor(p.primary)
                statusDotView?.alpha = 1f
                insertBtnText?.text = "Working…"
            }
            else -> {
                micToggleGlyph?.setGlyph(VectorGlyphView.Glyph.MIC, p.onPrimaryContainer)
                bg.setColor(p.primaryContainer)
                bg.cornerRadius = 22f * dp
                dotBg?.setColor(Color.parseColor("#34D399"))
                statusDotView?.alpha = 1f
                insertBtnText?.text = "Insert"
            }
        }
    }

    private fun langShortCode(code: String): String = when (code) {
        "fa" -> "FA"
        "en" -> "EN"
        "" -> "Auto"
        else -> code.uppercase()
    }

    private fun makeChip(text: String, bg: Int, fg: Int, dp: Float): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(fg)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding((11 * dp).toInt(), (5 * dp).toInt(), (11 * dp).toInt(), (5 * dp).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * dp
                setColor(bg)
            }
        }

    private fun makeCircleIconBtn(
        glyph: VectorGlyphView.Glyph,
        bg: Int,
        fg: Int,
        sizePx: Int,
        iconPx: Int
    ): FrameLayout = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bg)
        }
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        addView(
            VectorGlyphView(this@VoxOverlayService, glyph, fg).apply {
                layoutParams = FrameLayout.LayoutParams(iconPx, iconPx).apply {
                    gravity = Gravity.CENTER
                }
            }
        )
    }

    private fun hSpace(widthPx: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, 1)
    }

    /** Minimal Nothing-style 5-bar crisp monochrome audio emblem. */
    private class LiquidWaveGlyphView(context: Context, private val barColor: Int) : View(context) {
        private var cancelMode = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = barColor
        }
        private val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        private val rect = RectF()
        private val heights = floatArrayOf(0.32f, 0.64f, 0.96f, 0.60f, 0.30f)

        fun setCancelMode(cancel: Boolean) {
            if (cancelMode != cancel) {
                cancelMode = cancel
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f

            if (cancelMode) {
                val d = min(w, h) * 0.25f
                closePaint.strokeWidth = min(w, h) * 0.11f
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, closePaint)
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, closePaint)
                return
            }

            paint.shader = null
            paint.color = barColor
            val count = heights.size
            val barW = w * 0.11f
            val gap = w * 0.088f
            val totalW = count * barW + (count - 1) * gap
            val startX = (w - totalW) / 2f
            val r = barW / 2f

            for (i in 0 until count) {
                val barH = h * heights[i] * 0.74f
                val x = startX + i * (barW + gap)
                rect.set(x, cy - barH / 2f, x + barW, cy + barH / 2f)
                canvas.drawRoundRect(rect, r, r, paint)
            }
        }
    }

    /** Crisp custom vector icons (zero blurry Unicode symbols). */
    private class VectorGlyphView(
        context: Context,
        private var glyph: Glyph,
        private var tint: Int
    ) : View(context) {
        enum class Glyph { MIC, STOP, CLOSE, UNDO, SEND }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tint
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = tint
        }
        private val rect = RectF()
        private val path = Path()

        fun setGlyph(newGlyph: Glyph, newTint: Int) {
            glyph = newGlyph
            tint = newTint
            fillPaint.color = newTint
            strokePaint.color = newTint
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val u = min(width, height) / 24f
            strokePaint.strokeWidth = 2.2f * u

            when (glyph) {
                Glyph.MIC -> {
                    rect.set(cx - 2.9f * u, cy - 7.4f * u, cx + 2.9f * u, cy + 0.6f * u)
                    canvas.drawRoundRect(rect, 2.9f * u, 2.9f * u, fillPaint)
                    rect.set(cx - 5.6f * u, cy - 3.6f * u, cx + 5.6f * u, cy + 4.0f * u)
                    canvas.drawArc(rect, 0f, 180f, false, strokePaint)
                    canvas.drawLine(cx, cy + 4.0f * u, cx, cy + 7.2f * u, strokePaint)
                    canvas.drawLine(cx - 3.4f * u, cy + 7.2f * u, cx + 3.4f * u, cy + 7.2f * u, strokePaint)
                }
                Glyph.STOP -> {
                    rect.set(cx - 5.2f * u, cy - 5.2f * u, cx + 5.2f * u, cy + 5.2f * u)
                    canvas.drawRoundRect(rect, 2.2f * u, 2.2f * u, fillPaint)
                }
                Glyph.CLOSE -> {
                    val d = 5.2f * u
                    canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
                    canvas.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint)
                }
                Glyph.UNDO -> {
                    path.reset()
                    path.moveTo(cx - 6.2f * u, cy - 1.0f * u)
                    path.lineTo(cx - 2.0f * u, cy - 5.2f * u)
                    path.moveTo(cx - 6.2f * u, cy - 1.0f * u)
                    path.lineTo(cx - 2.0f * u, cy + 3.2f * u)
                    path.moveTo(cx - 5.8f * u, cy - 1.0f * u)
                    path.lineTo(cx + 2.6f * u, cy - 1.0f * u)
                    rect.set(cx - 0.8f * u, cy - 1.0f * u, cx + 6.0f * u, cy + 5.8f * u)
                    path.arcTo(rect, -90f, 180f)
                    canvas.drawPath(path, strokePaint)
                }
                Glyph.SEND -> {
                    path.reset()
                    path.moveTo(cx - 7.5f * u, cy - 0.4f * u)
                    path.lineTo(cx + 7.8f * u, cy - 6.6f * u)
                    path.lineTo(cx + 3.4f * u, cy + 7.2f * u)
                    path.lineTo(cx - 0.4f * u, cy + 1.4f * u)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
            }
        }
    }

    /** Telegram-style vertical rounded equalizer waveform bars. */
    private class TelegramWaveBarsView(
        context: Context,
        private val barColor: Int,
        private val barCount: Int = 32
    ) : View(context) {
        private val bars = FloatArray(barCount) { 0.14f }
        private val targets = FloatArray(barCount) { 0.14f }
        private var animating = false
        private var lastFrameNanos = 0L
        private var sampleTick = 0
        private val rect = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = barColor
        }

        fun pushAmplitude(amp: Float) {
            val clamped = amp.coerceIn(0.10f, 1f)
            System.arraycopy(targets, 1, targets, 0, barCount - 1)
            // Subtle organic variation between adjacent bars
            val jitter = if ((sampleTick++ and 1) == 0) 0.92f else 1.06f
            targets[barCount - 1] = (clamped * jitter).coerceIn(0.10f, 1f)
        }

        fun startAnimation() {
            if (animating) return
            animating = true
            lastFrameNanos = System.nanoTime()
            postInvalidateOnAnimation()
        }

        fun stopAnimation() {
            animating = false
            targets.fill(0.12f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val now = System.nanoTime()
            val dt = if (lastFrameNanos == 0L) 0.016f else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = now
            val lerp = min(1f, dt * 14f)

            val slot = w / barCount
            val barW = max(2f * resources.displayMetrics.density, slot * 0.52f)
            val r = barW / 2f
            val cy = h / 2f
            val maxBarH = h * 0.92f
            val minBarH = max(barW, h * 0.16f)
            val alphaR = Color.red(barColor)
            val alphaG = Color.green(barColor)
            val alphaB = Color.blue(barColor)

            var moving = false
            for (i in 0 until barCount) {
                val target = if (animating) targets[i] else 0.12f
                val diff = target - bars[i]
                bars[i] += diff * lerp
                if (abs(diff) > 0.01f) moving = true

                val barH = (minBarH + (maxBarH - minBarH) * bars[i]).coerceAtMost(maxBarH)
                val x = i * slot + (slot - barW) / 2f
                // Soft fade at edges just like Telegram's voice scrubber
                val edgeFade = (min(i, barCount - 1 - i) / 4f).coerceIn(0.35f, 1f)
                paint.color = Color.argb((235 * edgeFade).toInt(), alphaR, alphaG, alphaB)
                rect.set(x, cy - barH / 2f, x + barW, cy + barH / 2f)
                canvas.drawRoundRect(rect, r, r, paint)
            }

            if (animating || moving) {
                postInvalidateOnAnimation()
            }
        }
    }
}
