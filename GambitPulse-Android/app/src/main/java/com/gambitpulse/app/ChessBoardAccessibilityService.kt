package com.gambitpulse.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Opt-in reader limited to the chess app selected by the user.
 * It reconstructs a position only when a complete numbered SAN history is
 * exposed by the app's accessibility tree; it never guesses missing moves.
 */
class ChessBoardAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 180L
            packageNames = null
        }
        saveStatus("Accessibility reader connected. Open the selected chess app.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val target = targetPackage()
        if (target.isBlank() || event.packageName?.toString() != target) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return

        val root = rootInActiveWindow ?: return
        val visibleText = ArrayList<String>()
        collectVisibleText(root, visibleText, 0)
        if (visibleText.isEmpty()) return

        val reconstructed = AccessibleChessPosition.reconstruct(visibleText)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val sideToMove = detectSideToMove(visibleText)
        val sideEdit = prefs.edit()
            .putString(KEY_PACKAGE, target)
            .putLong(KEY_SIDE_CAPTURED_AT, System.currentTimeMillis())
        if (sideToMove == null) sideEdit.remove(KEY_SIDE_TO_MOVE)
        else sideEdit.putString(KEY_SIDE_TO_MOVE, sideToMove)
        sideEdit.apply()
        if (reconstructed == null) {
            prefs.edit()
                .remove(KEY_FEN)
                .remove(KEY_MOVE_TEXT)
                .putString(KEY_PACKAGE, target)
                .putLong(KEY_CAPTURED_AT, System.currentTimeMillis())
                .putString(KEY_STATUS, "Chess app does not currently expose a complete move list from move 1. Waiting; Stockfish is paused to prevent inaccurate moves.")
                .apply()
            return
        }

        prefs.edit()
            .putString(KEY_FEN, reconstructed.fen)
            .putString(KEY_MOVE_TEXT, reconstructed.sanMoves.joinToString(" "))
            .putString(KEY_PACKAGE, target)
            .putLong(KEY_CAPTURED_AT, System.currentTimeMillis())
            .putString(KEY_STATUS, "Rebuilt full position from ${reconstructed.sanMoves.size} legal moves.")
            .apply()
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 20 || out.size >= 500) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 20_000 }?.let(out::add)
        node.contentDescription?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 20_000 }?.let(out::add)
        for (i in 0 until minOf(node.childCount, 100)) {
            collectVisibleText(node.getChild(i), out, depth + 1)
            if (out.size >= 500) break
        }
    }

    /**
     * Only accept explicit turn indicators exposed by the chess app.
     * Never infer whose turn it is from piece placement alone.
     */
    private fun detectSideToMove(text: List<String>): String? {
        val content = text.joinToString(" ").lowercase()
            .replace(Regex("[’]"), "'")
            .replace(Regex("\\s+"), " ")
        val white = Regex("\\b(?:white\\s+to\\s+move|white'?s?\\s+turn|white\\s+plays)\\b")
        val black = Regex("\\b(?:black\\s+to\\s+move|black'?s?\\s+turn|black\\s+plays)\\b")
        return when {
            white.containsMatchIn(content) && !black.containsMatchIn(content) -> "w"
            black.containsMatchIn(content) && !white.containsMatchIn(content) -> "b"
            else -> null
        }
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
        const val KEY_FEN = "accessibility_verified_fen"
        const val KEY_MOVE_TEXT = "accessibility_verified_moves"
        const val KEY_PACKAGE = "accessibility_chess_package"
        const val KEY_CAPTURED_AT = "accessibility_chess_captured_at"
        const val KEY_STATUS = "accessibility_chess_status"
        const val KEY_SIDE_TO_MOVE = "accessibility_side_to_move"
        const val KEY_SIDE_CAPTURED_AT = "accessibility_side_captured_at"
    }
}
