package com.vox.stt.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import java.lang.ref.WeakReference

/**
 * Lightweight AccessibilityService that:
 * 1. Detects when an editable text input is focused OR the soft keyboard is visibly open
 *    (excluding Vox itself), with a short hide debounce so rapid focus flicker never drops the bubble.
 * 2. Inserts dictated text directly into the currently focused text field in any app.
 */
class VoxAccessibilityService : AccessibilityService() {

    companion object {
        private const val HIDE_DEBOUNCE_MS = 280L

        @Volatile
        private var instanceRef: WeakReference<VoxAccessibilityService>? = null

        @Volatile
        var isInputActiveNow: Boolean = false
            private set

        val instance: VoxAccessibilityService?
            get() = instanceRef?.get()

        val isRunning: Boolean
            get() = instance != null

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
    private val hideRunnable = Runnable {
        if (!lastShouldShow && Settings.canDrawOverlays(this)) {
            sendOverlayAction(VoxOverlayService.ACTION_HIDE_IF_COLLAPSED, foreground = false)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        evaluateInputState(force = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        evaluateInputState(force = false)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(hideRunnable)
        isInputActiveNow = false
        instanceRef = null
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
            if (pkg == "com.sec.android.app.launcher" || pkg == "com.google.android.apps.nexuslauncher") return false
            focused.isEditable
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
