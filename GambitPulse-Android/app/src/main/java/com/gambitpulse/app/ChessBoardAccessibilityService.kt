package com.gambitpulse.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Opt-in, target-app-only reader for visible chess notation and accessible piece labels.
 * It deliberately stores only chess-like tokens, never arbitrary screen text.
 */
class ChessBoardAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        val target = targetPackage()
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 180L
            // Package filtering is enforced below against the user's current selection.
            // Leaving this null lets the user change the selected app without re-enabling the service.
            packageNames = null
        }
        saveStatus("Accessibility reader connected for ${target.ifBlank { "no selected app" }}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val target = targetPackage()
        if (target.isBlank() || event.packageName?.toString() != target) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return

        val root = rootInActiveWindow ?: return
        val tokens = LinkedHashSet<String>()
        collectChessTokens(root, tokens, 0)
        if (tokens.isNotEmpty()) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_TOKENS, tokens.take(160).joinToString("\n"))
                .putString(KEY_PACKAGE, target)
                .putLong(KEY_CAPTURED_AT, System.currentTimeMillis())
                .putString(KEY_STATUS, "Read ${tokens.size} chess notation/piece labels from $target")
                .apply()
        }
    }

    private fun collectChessTokens(node: AccessibilityNodeInfo?, out: MutableSet<String>, depth: Int) {
        if (node == null || depth > 18 || out.size >= 160) return
        addIfChessRelated(node.text?.toString(), out)
        addIfChessRelated(node.contentDescription?.toString(), out)
        for (i in 0 until minOf(node.childCount, 80)) {
            collectChessTokens(node.getChild(i), out, depth + 1)
            if (out.size >= 160) break
        }
    }

    private fun addIfChessRelated(raw: String?, out: MutableSet<String>) {
        val value = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return
        if (value.isBlank() || value.length > 80) return
        val normalized = value.trim().removePrefix("•").trim()
        val move = MOVE_TOKEN.matches(normalized)
        val piece = PIECE_LABEL.containsMatchIn(normalized)
        val square = SQUARE_LABEL.matches(normalized)
        if (move || piece || square) out.add(normalized)
    }

    private fun targetPackage(): String =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString("selected_chess_app", "") ?: ""

    private fun saveStatus(value: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_STATUS, value).apply()
    }

    override fun onInterrupt() {
        saveStatus("Accessibility reader interrupted")
    }

    companion object {
        private const val PREFS = "gambitpulse_settings"
        const val KEY_TOKENS = "accessibility_chess_tokens"
        const val KEY_PACKAGE = "accessibility_chess_package"
        const val KEY_CAPTURED_AT = "accessibility_chess_captured_at"
        const val KEY_STATUS = "accessibility_chess_status"

        private val MOVE_TOKEN = Regex(
            "(?i)^(?:(?:[0-9]{1,3})\\.{1,3}\\s*)?(?:O-O(?:-O)?|0-0(?:-0)?|[KQRBN]?[a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?[+#]?|[a-h][1-8])(?:\\s*e\\.p\\.)?$"
        )
        private val SQUARE_LABEL = Regex("(?i)^[a-h][1-8]$")
        private val PIECE_LABEL = Regex(
            "(?i)^(?:white|black)\\s+(?:king|queen|rook|bishop|knight|pawn)(?:\\s+(?:on|at)\\s+[a-h][1-8])?$"
        )
    }
}
