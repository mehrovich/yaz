package com.vox.stt.ime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.LocalStore
import com.vox.stt.data.ModelCatalog
import com.vox.stt.data.ModelManager
import com.vox.stt.engine.LiveSpeechEngine
import com.vox.stt.engine.WhisperEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Lightweight, ultra-fast Material 3 Expressive Android Voice Keyboard (IME).
 * Works in any app (Telegram, WhatsApp, Chrome, Notes, etc.) with instant word-by-word
 * Persian & English Live streaming or Offline Whisper fallback.
 */
class VoxImeService : InputMethodService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var store: LocalStore
    private lateinit var modelManager: ModelManager
    private lateinit var liveEngine: LiveSpeechEngine
    private val audioEngine = AudioEngine()
    private val whisperEngine = WhisperEngine()

    private var isListening = false
    private var isDecodingWhisper = false
    private var useLiveEngine = true
    private var langCode = "fa"

    // Views
    private var statusView: TextView? = null
    private var enginePill: TextView? = null
    private var langPill: TextView? = null
    private var micButton: TextView? = null
    private var waveView: ImeWaveformView? = null

    private var backspaceRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        store = LocalStore(this)
        modelManager = ModelManager(this)
        liveEngine = LiveSpeechEngine(this)
        syncSettings()
    }

    private fun syncSettings() {
        val s = store.loadSettings()
        langCode = s.languageCode.ifEmpty { "fa" }
        useLiveEngine = s.engineMode != "whisper"
    }

    override fun onCreateInputView(): View {
        syncSettings()
        val dp = resources.displayMetrics.density
        fun Int.dp() = (this * dp).toInt()

        val bgColor = Color.parseColor("#11141B")
        val surfaceHigh = Color.parseColor("#1E2430")
        val surfaceChip = Color.parseColor("#273042")
        val textPrimary = Color.parseColor("#E6ECF5")
        val textSecondary = Color.parseColor("#9BA6BA")
        val primaryAccent = Color.parseColor("#A8C7FA")
        val onPrimary = Color.parseColor("#062E6F")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            setPadding(16.dp(), 12.dp(), 16.dp(), 16.dp())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Top Bar: Engine pill + Status + Language pill
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        enginePill = makePill(
            text = if (useLiveEngine) "⚡ Live" else "🔒 Whisper",
            bgColor = surfaceChip,
            textColor = primaryAccent,
            dp = dp
        ).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                stopListening()
                useLiveEngine = !useLiveEngine
                val cur = store.loadSettings()
                store.saveSettings(cur.copy(engineMode = if (useLiveEngine) "live" else "whisper"))
                updateHeaderPills()
                updateStatus(if (useLiveEngine) "Live mode · Tap mic" else "Offline Whisper · Tap mic")
            }
        }

        statusView = TextView(this).apply {
            text = "Tap mic to speak"
            setTextColor(textSecondary)
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = 8.dp()
                marginEnd = 8.dp()
            }
        }

        langPill = makePill(
            text = langLabel(langCode),
            bgColor = surfaceChip,
            textColor = textPrimary,
            dp = dp
        ).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                val wasListening = isListening
                stopListening()
                langCode = when (langCode) {
                    "fa" -> "en"
                    "en" -> ""
                    else -> "fa"
                }
                val cur = store.loadSettings()
                store.saveSettings(cur.copy(languageCode = langCode))
                updateHeaderPills()
                if (wasListening) startListening()
            }
        }

        topBar.addView(enginePill)
        topBar.addView(statusView)
        topBar.addView(langPill)
        root.addView(topBar)

        // Center: Waveform + Hero Mic Button
        val centerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 14.dp(), 0, 14.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        waveView = ImeWaveformView(this, primaryAccent, surfaceChip).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                44.dp()
            ).apply {
                bottomMargin = 14.dp()
            }
        }
        centerBox.addView(waveView)

        val micHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        micButton = TextView(this).apply {
            text = "🎤"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(onPrimary)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 36f * dp
                setColor(primaryAccent)
            }
            layoutParams = FrameLayout.LayoutParams(72.dp(), 72.dp())
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                if (isListening) stopListening() else startListening()
            }
        }
        micHolder.addView(micButton)
        centerBox.addView(micHolder)
        root.addView(centerBox)

        // Bottom Action Row: Keyboard Switch | Space | Backspace | Send/Enter
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                46.dp()
            )
        }

        val switchKbBtn = makeActionKey("⌨", surfaceHigh, textPrimary, dp, weight = 1f).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                stopListening()
                switchBackToPreviousKeyboard()
            }
        }

        val spaceBtn = makeActionKey("Space", surfaceHigh, textSecondary, dp, weight = 1.8f).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                currentInputConnection?.finishComposingText()
                currentInputConnection?.commitText(" ", 1)
            }
        }

        val backspaceBtn = makeActionKey("⌫", surfaceHigh, textPrimary, dp, weight = 1.1f).apply {
            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        deleteOneChar()
                        val r = object : Runnable {
                            override fun run() {
                                deleteOneChar()
                                handler.postDelayed(this, 65L)
                            }
                        }
                        backspaceRunnable = r
                        handler.postDelayed(r, 380L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        backspaceRunnable?.let { handler.removeCallbacks(it) }
                        backspaceRunnable = null
                        true
                    }
                    else -> false
                }
            }
        }

        val enterBtn = makeActionKey("↵", Color.parseColor("#0842A0"), Color.parseColor("#D3E3FD"), dp, weight = 1.1f).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                performEnterOrSend()
            }
        }

        bottomBar.addView(switchKbBtn)
        bottomBar.addView(space(8.dp()))
        bottomBar.addView(spaceBtn)
        bottomBar.addView(space(8.dp()))
        bottomBar.addView(backspaceBtn)
        bottomBar.addView(space(8.dp()))
        bottomBar.addView(enterBtn)
        root.addView(bottomBar)

        updateHeaderPills()
        updateMicVisuals()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        syncSettings()
        updateHeaderPills()
        // Auto-start listening immediately when switching to Vox Voice keyboard
        if (!isListening && !isDecodingWhisper) {
            startListening()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopListening()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        stopListening()
        liveEngine.destroy()
        scope.launch { whisperEngine.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            updateStatus("Open Vox app once to grant Mic permission")
            return
        }

        if (useLiveEngine && liveEngine.isAvailable) {
            isListening = true
            updateMicVisuals()
            updateStatus("Listening (${langLabel(langCode)})…")
            liveEngine.start(langCode, object : LiveSpeechEngine.Callback {
                override fun onReady() {
                    updateStatus("Speak now (${langLabel(langCode)})…")
                }

                override fun onRms(normalizedAmplitude: Float) {
                    waveView?.pushAmplitude(normalizedAmplitude)
                }

                override fun onPartial(text: String) {
                    currentInputConnection?.setComposingText(text, 1)
                }

                override fun onFinalSegment(text: String) {
                    currentInputConnection?.commitText("$text ", 1)
                }

                override fun onError(message: String, fatal: Boolean) {
                    if (fatal) {
                        isListening = false
                        waveView?.clear()
                        updateMicVisuals()
                        updateStatus(message)
                    }
                }

                override fun onStopped() {
                    isListening = false
                    waveView?.clear()
                    updateMicVisuals()
                    updateStatus("Tap mic to speak")
                }
            })
        } else {
            // Offline Whisper mode inside IME
            val settings = store.loadSettings()
            val spec = ModelCatalog.byId(settings.selectedModelId)
            val paths = modelManager.resolve(spec)
            if (paths == null) {
                updateStatus("No offline Whisper model installed")
                return
            }
            isListening = true
            updateMicVisuals()
            updateStatus("Recording (${spec.shortName})…")

            val ok = audioEngine.start(enablePhraseStreaming = false, onPhraseReady = null)
            if (!ok) {
                isListening = false
                updateMicVisuals()
                updateStatus("Microphone busy")
                return
            }

            // Poll amplitude for waveform
            val ampPoll = object : Runnable {
                override fun run() {
                    if (!isListening || useLiveEngine) return
                    waveView?.pushAmplitude(audioEngine.latestAmplitude)
                    handler.postDelayed(this, 33L)
                }
            }
            handler.post(ampPoll)

            // Warm up model while user speaks
            scope.launch {
                runCatching {
                    whisperEngine.loadModel(paths, langCode, settings.numThreads, settings.provider)
                }
            }
        }
    }

    private fun stopListening() {
        if (!isListening) return
        if (useLiveEngine) {
            isListening = false
            liveEngine.stop()
            waveView?.clear()
            updateMicVisuals()
            updateStatus("Tap mic to speak")
        } else {
            isListening = false
            val samples = audioEngine.stop()
            waveView?.clear()
            isDecodingWhisper = true
            updateMicVisuals()
            updateStatus("Transcribing offline…")

            scope.launch {
                try {
                    val settings = store.loadSettings()
                    val spec = ModelCatalog.byId(settings.selectedModelId)
                    val paths = modelManager.resolve(spec)
                    if (paths != null) {
                        whisperEngine.loadModel(paths, langCode, settings.numThreads, settings.provider)
                        val result = whisperEngine.transcribe(samples, audioEngine, backgroundPriority = false)
                        if (result.text.isNotEmpty()) {
                            currentInputConnection?.commitText("${result.text} ", 1)
                            updateStatus("Done (${result.metrics.inferenceTimeMs}ms)")
                        } else {
                            updateStatus("No speech detected")
                        }
                    }
                } catch (e: Exception) {
                    updateStatus("Error: ${e.message ?: "Decode failed"}")
                } finally {
                    isDecodingWhisper = false
                    updateMicVisuals()
                }
            }
        }
    }

    private fun deleteOneChar() {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()
        val selected = ic.getSelectedText(0)
        if (selected != null && selected.isNotEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun performEnterOrSend() {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        val isMultiLine = (currentInputEditorInfo?.inputType ?: 0) and
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0

        if (!isMultiLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private fun switchBackToPreviousKeyboard() {
        val switched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchToPreviousInputMethod()
        } else {
            @Suppress("DEPRECATION")
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            @Suppress("DEPRECATION")
            imm.switchToLastInputMethod(window?.window?.attributes?.token)
        }
        if (!switched) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
    }

    private fun updateHeaderPills() {
        enginePill?.text = if (useLiveEngine) "⚡ Live" else "🔒 Whisper"
        langPill?.text = langLabel(langCode)
    }

    private fun updateStatus(msg: String) {
        statusView?.text = msg
    }

    private fun updateMicVisuals() {
        val dp = resources.displayMetrics.density
        val btn = micButton ?: return
        val bg = btn.background as? GradientDrawable ?: return
        when {
            isListening -> {
                btn.text = "■"
                btn.setTextColor(Color.parseColor("#690005"))
                bg.setColor(Color.parseColor("#FFB4AB"))
                bg.cornerRadius = 22f * dp
            }
            isDecodingWhisper -> {
                btn.text = "…"
                btn.setTextColor(Color.parseColor("#062E6F"))
                bg.setColor(Color.parseColor("#A8C7FA"))
                bg.cornerRadius = 36f * dp
            }
            else -> {
                btn.text = "🎤"
                btn.setTextColor(Color.parseColor("#062E6F"))
                bg.setColor(Color.parseColor("#A8C7FA"))
                bg.cornerRadius = 36f * dp
            }
        }
    }

    private fun langLabel(code: String): String = when (code) {
        "fa" -> "فارسی"
        "en" -> "EN"
        "" -> "Auto"
        else -> code.uppercase()
    }

    private fun makePill(text: String, bgColor: Int, textColor: Int, dp: Float): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(textColor)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * dp
                setColor(bgColor)
            }
        }

    private fun makeActionKey(
        label: String,
        bgColor: Int,
        textColor: Int,
        dp: Float,
        weight: Float
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(textColor)
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * dp
            setColor(bgColor)
        }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)
    }

    private fun space(widthPx: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, 1)
    }

    /** Zero-allocation custom Canvas waveform for smooth 120Hz IME rendering. */
    private class ImeWaveformView(
        context: Context,
        private val activeColor: Int,
        private val idleColor: Int
    ) : View(context) {
        private val barCount = 28
        private val bars = FloatArray(barCount)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        fun pushAmplitude(amp: Float) {
            System.arraycopy(bars, 1, bars, 0, barCount - 1)
            bars[barCount - 1] = amp.coerceIn(0f, 1f)
            postInvalidateOnAnimation()
        }

        fun clear() {
            bars.fill(0f)
            postInvalidateOnAnimation()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val gap = 6f * resources.displayMetrics.density
            val barW = max(4f, (w - gap * (barCount - 1)) / barCount)
            val minH = 6f * resources.displayMetrics.density
            val centerY = h / 2f

            for (i in 0 until barCount) {
                val amp = bars[i]
                val barH = minH + amp * (h - minH)
                val x = i * (barW + gap)
                paint.color = if (amp > 0.04f) activeColor else idleColor
                rect.set(x, centerY - barH / 2f, x + barW, centerY + barH / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
            }
        }
    }
}
