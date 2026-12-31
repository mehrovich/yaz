package com.vox.stt.overlay

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Lightweight AccessibilityService that:
 * 1. Detects when an editable text input is focused OR the soft keyboard is visibly open
 *    (excluding Vox itself), with a short hide debounce so rapid focus flicker never drops the bubble.
 * 2. Inserts dictated text directly into the currently focused text field in any app.
 */
class VoxAccessibilityService : AccessibilityService() {

    companion object {
        private const val HIDE_DEBOUNCE_MS = 120L
        private const val EVAL_COALESCE_MS = 60L
        private const val WINDOW_RECHECK_MS = 280L

        @Volatile
        private var instanceRef: WeakReference<VoxAccessibilityService>? = null

        @Volatile
        var isInputActiveNow: Boolean = false
            private set

        val instance: VoxAccessibilityService?
            get() = instanceRef?.get()

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        val isRunning: Boolean
            get() = instance != null

        /**
         * True if the user enabled Yaz in Accessibility Settings — even if an aggressive OEM
         * killer (e.g. Xiaomi OneKeyClean) stopped the process and marked it crashed.
         */
        fun isEnabledInSettings(context: Context): Boolean {
            return try {
                val expected = ComponentName(context, VoxAccessibilityService::class.java).flattenToString()
                val enabledServices = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                val splitter = TextUtils.SimpleStringSplitter(':')
                splitter.setString(enabledServices)
                while (splitter.hasNext()) {
                    if (splitter.next().equals(expected, ignoreCase = true)) {
                        return true
                    }
                }
                false
            } catch (_: Exception) {
                false
            }
        }

        fun isXiaomiFamily(): Boolean {
            val m = Build.MANUFACTURER.orEmpty().lowercase()
            val b = Build.BRAND.orEmpty().lowercase()
            return m in setOf("xiaomi", "redmi", "poco") || b in setOf("xiaomi", "redmi", "poco")
        }

        /** Opens MIUI/HyperOS AutoStart settings directly, falling back to App Info. */
        fun openAutoStartSettings(context: Context) {
            val candidates = listOf(
                Intent("miui.intent.action.OP_AUTO_START").apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                },
                Intent().apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"
                    )
                },
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                )
            )
            for (intent in candidates) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (opened) return
            }
        }

        fun insertTextIntoFocusedField(text: String): Boolean {
            val svc = instance ?: return false
            return svc.insertTextInternal(text)
        }

        /** Returns the visible soft keyboard height in px, or 0 if hidden. */
        fun currentKeyboardHeightPx(): Int {
            val svc = instance ?: return 0
            return try {
                val rect = Rect()
                var maxH = 0
                svc.windows?.forEach { w ->
                    if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        w.getBoundsInScreen(rect)
                        if (rect.height() > maxH) maxH = rect.height()
                    }
                }
                maxH
            } catch (_: Exception) {
                0
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastShouldShow = false
    private val evalRunnable = Runnable {
        evaluateInputState(force = false)
    }
    private val hideRunnable = Runnable {
        if (!lastShouldShow && Settings.canDrawOverlays(this)) {
            sendOverlayAction(VoxOverlayService.ACTION_HIDE_IF_COLLAPSED, foreground = false)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isRunningFlow.value = true
        evaluateInputState(force = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Coalesce rapid event bursts so we don't spam synchronous findFocus() IPC on the UI thread.
        handler.removeCallbacks(evalRunnable)
        handler.postDelayed(evalRunnable, EVAL_COALESCE_MS)
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            handler.postDelayed(evalRunnable, WINDOW_RECHECK_MS)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(evalRunnable)
        isInputActiveNow = false
        instanceRef = null
        _isRunningFlow.value = false
        super.onDestroy()
    }

    private fun sendOverlayAction(action: String, foreground: Boolean) {
        val intent = Intent(this, VoxOverlayService::class.java).apply {
            this.action = action
        }
        try {
            if (foreground) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun evaluateInputState(force: Boolean) {
        val shouldShow = isEditableInputActive()
        isInputActiveNow = shouldShow
        if (shouldShow) {
            handler.removeCallbacks(hideRunnable)
            // Always re-show if the overlay isn't actually visible (prevents stuck state!)
            val needsShow = force || !lastShouldShow || !VoxOverlayService.isBubbleShowing
            lastShouldShow = true
            if (needsShow && Settings.canDrawOverlays(this)) {
                sendOverlayAction(VoxOverlayService.ACTION_SHOW_BUBBLE, foreground = true)
            }
        } else if (force || lastShouldShow || VoxOverlayService.isBubbleShowing) {
            lastShouldShow = false
            handler.removeCallbacks(hideRunnable)
            handler.postDelayed(hideRunnable, HIDE_DEBOUNCE_MS)
        }
    }

    /**
     * Strictly true ONLY when an actual editable text input field has focus (outside Vox itself),
     * regardless of whether the soft keyboard is currently open or hidden.
     */
    private fun isEditableInputActive(): Boolean {
        val focused = try {
            findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (_: Exception) {
            null
        } ?: return false

        return try {
            val pkg = focused.packageName?.toString().orEmpty()
            if (pkg == packageName) return false
            if (pkg in setOf(
                    "com.sec.android.app.launcher",
                    "com.google.android.apps.nexuslauncher",
                    "com.miui.home"
                )
            ) return false
            focused.isEditable && focused.isVisibleToUser && currentKeyboardHeightPx() > 0
        } finally {
            @Suppress("DEPRECATION")
            focused.recycle()
        }
    }

    private fun insertTextInternal(text: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return try {
            if (!focused.isEditable) return false

            // 1. Prefer native ACTION_PASTE (clipboard is already populated right before calling this).
            //    This cleanly replaces any placeholder like WhatsApp's "Message" and respects cursor position!
            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return true
            }

            // 2. Fallback to ACTION_SET_TEXT with strict placeholder/hint filtering
            val existing = focused.text?.toString().orEmpty()
            val hint = focused.hintText?.toString().orEmpty()
            val looksLikeHint = focused.isShowingHintText ||
                (hint.isNotEmpty() && existing.equals(hint, ignoreCase = true)) ||
                existing.trim().lowercase() in setOf(
                    "message", "پیام", "type a message", "write a message", "write a message...",
                    "search", "جستجو", "add a comment...", "comment", "reply"
                )
            val cleanExisting = if (looksLikeHint) "" else existing

            val newText = if (cleanExisting.isEmpty()) {
                text
            } else if (cleanExisting.endsWith(" ") || cleanExisting.endsWith("\n")) {
                "$cleanExisting$text"
            } else {
                "$cleanExisting $text"
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (ok) {
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newText.length)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newText.length)
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            }
            ok
        } catch (_: Exception) {
            false
        } finally {
            @Suppress("DEPRECATION")
            focused.recycle()
        }
    }
}
