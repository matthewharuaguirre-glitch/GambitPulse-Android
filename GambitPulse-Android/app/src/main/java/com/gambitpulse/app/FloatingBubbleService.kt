package com.gambitpulse.app

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.HorizontalScrollView
import android.graphics.Color
import android.util.TypedValue

/**
 * ChessPulse floating assistant overlay for live screen-capture analysis.
 */
class FloatingBubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var compactBubble: TextView
    private lateinit var appLine: TextView
    private lateinit var captureLine: TextView
    private lateinit var diagnosticLog: TextView
    private val diagnosticEntries = ArrayDeque<String>()
    private lateinit var bestMoveLine: TextView
    private lateinit var analysisDetailLine: TextView
    private lateinit var sideToMoveLine: TextView
    private lateinit var enemyReplyLine: TextView
    private lateinit var enemyMoveText: TextView
    private var lastEnemyReply = ""
    private lateinit var params: WindowManager.LayoutParams
    private var attached = false
    private var expanded = true
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var moved = false
    private var selectedChessAppLabel = "Selected chess app"
    private var filipino = false
    private var selectedMode = "Crazy"
    private var compactStyle = false
    private val modeViews = mutableListOf<TextView>()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val preferences = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        filipino = preferences.getString("language", "en") == "fil"
        compactStyle = preferences.getString("bubble_style", "Glass") == "Compact"
        selectedMode = preferences.getString("assistant_mode", "Crazy") ?: "Crazy"
        buildOverlay()
        params = WindowManager.LayoutParams(
            dp(if (compactStyle) 248 else 276),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(14)
            y = dp(150)
        }
        windowManager.addView(root, params)
        attached = true
        buildCompactBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sessionPrefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        when (intent?.action) {
            ACTION_START_ANALYSIS -> {
                sessionPrefs.edit().putBoolean(KEY_ANALYSIS_ACTIVE, true).apply()
                selectedChessAppLabel = intent.getStringExtra(EXTRA_CHESS_APP_LABEL) ?: "Selected chess app"
                if (::appLine.isInitialized) appLine.text = (if (filipino) "App: " else "Target: ") + selectedChessAppLabel
            }
            ACTION_QUIT_ANALYSIS -> {
                quitAnalysis()
                return START_NOT_STICKY
            }
            ACTION_HIDE_FOR_CAPTURE -> setOverlayVisible(false)
            ACTION_RESTORE_AFTER_CAPTURE -> setOverlayVisible(true)
            ACTION_CAPTURE_STATUS -> {
                if (!sessionPrefs.getBoolean(KEY_ANALYSIS_ACTIVE, false)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val status = intent.getStringExtra(EXTRA_CAPTURE_STATUS) ?: "Waiting for screen capture"
                if (::captureLine.isInitialized) captureLine.text = status
                appendDiagnostic(status)
            }
            ACTION_ENGINE_RESULT -> {
                if (!sessionPrefs.getBoolean(KEY_ANALYSIS_ACTIVE, false)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val move = intent.getStringExtra(EXTRA_BEST_MOVE).orEmpty()
                val detail = intent.getStringExtra(EXTRA_ENGINE_DETAIL).orEmpty()
                lastEnemyReply = intent.getStringExtra(EXTRA_ENEMY_REPLY).orEmpty()
                val success = intent.getBooleanExtra(EXTRA_ENGINE_SUCCESS, false)
                if (::bestMoveLine.isInitialized) bestMoveLine.text =
                    if (success && move.isNotBlank()) move else if (filipino) "Walang galaw" else "Unavailable"
                if (::analysisDetailLine.isInitialized) analysisDetailLine.text = detail
                if (::enemyMoveText.isInitialized) {
                    enemyMoveText.text = if (lastEnemyReply.isBlank()) "Opponent reply: unavailable" else "Opponent reply: $lastEnemyReply"
                    refreshEnemyReplyVisibility()
                }
                if (::captureLine.isInitialized) captureLine.text =
                    if (success) { if (filipino) "Tapos ang Stockfish analysis" else "Stockfish analysis complete" } else detail
            }
        }
        return START_NOT_STICKY
    }

    private fun buildOverlay() {
        val accent = accentColor()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (compactStyle) 10 else 14), dp(if (compactStyle) 9 else 12), dp(if (compactStyle) 10 else 14), dp(if (compactStyle) 9 else 12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#E62B1B4A"), Color.parseColor("#E617172F"), Color.parseColor("#E6102236"))
            ).apply {
                cornerRadius = dp(if (compactStyle) 15 else 22).toFloat()
                setStroke(dp(1), accent)
            }
            elevation = dp(24).toFloat()
            setOnTouchListener(dragListener)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("♞", 25f, "#C9A8FF", true), LinearLayout.LayoutParams(dp(38), dp(38)))
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(label("ChessPulse", 15f, "#FFFFFF", true))
        titleBlock.addView(label("AI CHESS ASSISTANT", 8f, "#BBA8E7", true))
        header.addView(titleBlock, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(label("−", 24f, "#55E7FF", true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Minimize ChessPulse to floating circle"
            setOnClickListener { collapseToCircle() }
        }, LinearLayout.LayoutParams(dp(34), dp(38)))
        header.addView(label("×", 25f, "#E6DFFF", true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { quitAnalysis() }
        }, LinearLayout.LayoutParams(dp(34), dp(38)))
        root.addView(header)

        appLine = label("Target: " + selectedChessAppLabel, 10f, "#AFA8C8", false).apply {
            setPadding(0, dp(4), 0, dp(9))
        }
        root.addView(appLine)
        captureLine = label("Screen capture not started.", 9f, "#8F88A8", false).apply {
            setPadding(0, dp(2), 0, dp(8))
        }
        root.addView(captureLine)

        val diagnosticHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(4))
            background = rounded("#30244C", 10).apply { setStroke(dp(1), accent) }
        }
        diagnosticHeader.addView(label("◉", 12f, "#55DDF5", true))
        diagnosticHeader.addView(label("  ENGINE DIAGNOSTICS", 8f, "#D8C9FF", true))
        root.addView(diagnosticHeader, LinearLayout.LayoutParams(-1, dp(27)).apply { topMargin = dp(4) })
        diagnosticLog = label("Waiting for diagnostic events…", 8f, "#AFA8C8", false).apply {
            setPadding(dp(9), dp(7), dp(9), dp(7))
            setLineSpacing(dp(2).toFloat(), 1f)
            background = rounded("#211D39", 9).apply { setStroke(dp(1), Color.parseColor("#554D426F")) }
            maxLines = 7
        }
        root.addView(diagnosticLog, LinearLayout.LayoutParams(-1, dp(78)))

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded("#30244C", 13).apply { setStroke(dp(1), Color.parseColor("#665F4A91")) }
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        stats.addView(label("—", 19f, "#FFFFFF", true), LinearLayout.LayoutParams(dp(75), dp(30)))
        stats.addView(label("WAITING FOR BOARD", 9f, "#55E7FF", true), LinearLayout.LayoutParams(0, dp(30), 1f))
        stats.addView(label("NO FEN", 8f, "#BBA8E7", true))
        root.addView(stats)

        root.addView(label("BEST MOVE", 9f, "#BBA8E7", true).apply {
            setPadding(0, dp(10), 0, dp(2))
        })
        val best = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        best.addView(label("♞", 24f, "#55E7FF", true), LinearLayout.LayoutParams(dp(36), dp(36)))
        bestMoveLine = label(if (filipino) "Naghihintay..." else "Waiting...", 16f, "#FFFFFF", true)
        best.addView(bestMoveLine)
        root.addView(best)
        analysisDetailLine = label(if (filipino) "Wala pang engine analysis." else "No engine analysis yet.", 9f, "#BDB6D2", false).apply { setPadding(dp(2), dp(3), dp(2), dp(5)) }
        root.addView(analysisDetailLine)
        enemyMoveText = label("Opponent reply: unavailable", 11f, "#FFCF70", true).apply {
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = rounded("#352A26", 9)
        }
        root.addView(enemyMoveText)

        sideToMoveLine = label("", 10f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = rounded("#30244C", 9)
            setOnClickListener {
                val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
                val next = if ((prefs.getString("analysis_side_to_move", "w") ?: "w") == "w") "b" else "w"
                prefs.edit().putString("analysis_side_to_move", next).apply()
                refreshAnalysisControls()
            }
        }
        enemyReplyLine = label("", 10f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = rounded("#30244C", 9)
            setOnClickListener {
                val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
                prefs.edit().putBoolean("show_enemy_best_move", !prefs.getBoolean("show_enemy_best_move", false)).apply()
                refreshAnalysisControls()
                refreshEnemyReplyVisibility()
            }
        }
        val analysisControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sideToMoveLine, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(5) })
            addView(enemyReplyLine, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginStart = dp(5) })
        }
        root.addView(analysisControls)
        refreshAnalysisControls()
        refreshEnemyReplyVisibility()

        root.addView(label("No chess position has been recognized yet.", 11f, "#D5C9EF", false).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded("#211D39", 11)
        }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(5) })

        root.addView(label("MODES", 8f, "#9C91B8", true).apply {
            setPadding(0, dp(9), 0, dp(4))
        })
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val modeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        listOf("Crazy", "Aggressive", "Trapper", "Defensive", "Positional", "Counterattacker", "Endgame Specialist").forEach { mode ->
            val chip = label(mode, 9f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(9), 0, dp(9), 0)
                background = rounded(if (mode == selectedMode) "#583A88" else "#242039", 10).apply {
                    setStroke(dp(1), if (mode == selectedMode) accentColor() else Color.parseColor("#554D426F"))
                }
                setOnClickListener {
                    selectedMode = mode
                    getSharedPreferences("gambitpulse_settings", MODE_PRIVATE).edit().putString("assistant_mode", mode).apply()
                    refreshModes()
                    if (attached) {
                        (root.background?.mutate() as? GradientDrawable)?.setStroke(dp(1), accentColor())
                    }
                }
            }
            modeViews.add(chip)
            modes.addView(chip, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(5) })
        }
        modeScroll.addView(modes)
        root.addView(modeScroll)

        root.addView(label("Analysis will appear after a valid board position is recognized.", 9f, "#8F88A8", false).apply {
            setPadding(0, dp(8), 0, dp(5))
        })

        root.addView(label("Quit Analysis", 11f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            background = rounded("#73384C", 11).apply { setStroke(dp(1), Color.parseColor("#D56A91")) }
            setOnClickListener { quitAnalysis() }
        }, LinearLayout.LayoutParams(-1, dp(34)))
    }


    private fun appendDiagnostic(message: String) {
        if (!::diagnosticLog.isInitialized) return
        val clean = message.replace('\n', ' ').take(150)
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        diagnosticEntries.addLast("$stamp  $clean")
        while (diagnosticEntries.size > 7) diagnosticEntries.removeFirst()
        diagnosticLog.text = diagnosticEntries.joinToString("\n")
        val lower = clean.lowercase(java.util.Locale.US)
        val color = when {
            lower.contains("fail") || lower.contains("error") || lower.contains("timeout") || lower.contains("no bestmove") -> "#FF6B7A"
            lower.contains("complete") || lower.contains("bestmove received") || lower.contains("ready") -> "#63E6A5"
            lower.contains("search") || lower.contains("depth") || lower.contains("uci") -> "#55DDF5"
            else -> "#C9BCE8"
        }
        diagnosticLog.setTextColor(Color.parseColor(color))
    }

    private fun quitAnalysis() {
        getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            .edit().putBoolean(KEY_ANALYSIS_ACTIVE, false).apply()
        // Stop MediaProjection as well as this overlay service.
        stopService(Intent(this, ScreenCaptureService::class.java))
        stopSelf()
    }

    private fun buildCompactBubble() {
        compactBubble = TextView(this).apply {
            text = "♞"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            contentDescription = "Open ChessPulse assistant"
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#DD593B91"), Color.parseColor("#DD142B49"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), accentColor())
            }
            elevation = dp(20).toFloat()
            setOnTouchListener(compactTouchListener)
        }
    }

    /** Temporarily remove whichever assistant view is currently attached. */
    private fun setOverlayVisible(visible: Boolean) {
        if (!attached || !::params.isInitialized) return
        val current = if (expanded) root else compactBubble
        if (visible) {
            if (current.parent == null) windowManager.addView(current, params)
        } else {
            if (current.parent != null) windowManager.removeView(current)
        }
    }

    private fun collapseToCircle() {
        if (!attached || !expanded) return
        windowManager.removeView(root)
        params.width = dp(58)
        params.height = dp(58)
        windowManager.addView(compactBubble, params)
        expanded = false
    }

    private fun expandFromCircle() {
        if (!attached || expanded) return
        windowManager.removeView(compactBubble)
        params.width = dp(if (compactStyle) 248 else 276)
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        windowManager.addView(root, params)
        expanded = true
    }

    private val compactTouchListener = View.OnTouchListener { _, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                dragStartX = event.rawX
                dragStartY = event.rawY
                dragOriginX = params.x
                dragOriginY = params.y
                moved = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - dragStartX
                val dy = event.rawY - dragStartY
                if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) moved = true
                val maxX = (resources.displayMetrics.widthPixels - compactBubble.width).coerceAtLeast(0)
                val maxY = (resources.displayMetrics.heightPixels - compactBubble.height).coerceAtLeast(0)
                params.x = (dragOriginX + dx).toInt().coerceIn(0, maxX)
                params.y = (dragOriginY + dy).toInt().coerceIn(0, maxY)
                if (attached && !expanded) windowManager.updateViewLayout(compactBubble, params)
                true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) expandFromCircle() else snapToNearestEdge(compactBubble)
                true
            }
            else -> true
        }
    }

    private fun snapToNearestEdge(view: View) {
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val viewWidth = view.width.coerceAtLeast(dp(58))
        val viewHeight = view.height.coerceAtLeast(dp(58))
        val left = dp(8)
        val right = (screenWidth - viewWidth - dp(8)).coerceAtLeast(0)
        params.x = if (params.x + viewWidth / 2 < screenWidth / 2) left else right
        params.y = params.y.coerceIn(dp(8), (screenHeight - viewHeight - dp(8)).coerceAtLeast(dp(8)))
        if (attached) windowManager.updateViewLayout(view, params)
    }

    private fun refreshEnemyReplyVisibility() {
        if (!::enemyMoveText.isInitialized) return
        val enabled = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            .getBoolean("show_enemy_best_move", false)
        enemyMoveText.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun refreshAnalysisControls() {
        if (!::sideToMoveLine.isInitialized || !::enemyReplyLine.isInitialized) return
        val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        val side = prefs.getString("analysis_side_to_move", "w") ?: "w"
        val enemy = prefs.getBoolean("show_enemy_best_move", false)
        sideToMoveLine.text = "Turn: " + if (side == "w") "White" else "Black"
        enemyReplyLine.text = "Enemy reply: " + if (enemy) "ON" else "OFF"
        sideToMoveLine.contentDescription = "Change side to move. Current: " + if (side == "w") "White" else "Black"
        enemyReplyLine.contentDescription = "Show enemy best move: " + if (enemy) "on" else "off"
    }

    private fun refreshModes() {
        val modes = listOf("Crazy", "Aggressive", "Trapper", "Defensive", "Positional", "Counterattacker", "Endgame Specialist")
        modeViews.forEachIndexed { index, view ->
            view.background = rounded(if (modes[index] == selectedMode) "#583A88" else "#242039", 10).apply {
                setStroke(dp(1), if (modes[index] == selectedMode) accentColor() else Color.parseColor("#554D426F"))
            }
        }
    }

    private val dragListener = View.OnTouchListener { view, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                view.tag = floatArrayOf(event.rawX, event.rawY, params.x.toFloat(), params.y.toFloat())
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val start = view.tag as? FloatArray ?: return@OnTouchListener true
                val maxX = (resources.displayMetrics.widthPixels - root.width).coerceAtLeast(0)
                val maxY = (resources.displayMetrics.heightPixels - root.height).coerceAtLeast(0)
                params.x = (start[2] + event.rawX - start[0]).toInt().coerceIn(0, maxX)
                params.y = (start[3] + event.rawY - start[1]).toInt().coerceIn(0, maxY)
                if (attached) windowManager.updateViewLayout(root, params)
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                snapToNearestEdge(root)
                true
            }
            else -> true
        }
    }

    private fun label(text: String, size: Float, color: String, bold: Boolean) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun accentColor(): Int {
        val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        if (prefs.getBoolean("custom_colors", false)) {
            val modeHex = when (prefs.getString("assistant_mode", "Crazy")) {
                "Crazy" -> "#FF2E93"
                "Aggressive" -> "#FF3B30"
                "Trapper" -> "#FF9F0A"
                "Defensive" -> "#00D4FF"
                "Positional" -> "#30D158"
                "Counterattacker" -> "#9D4EDD"
                "Endgame Specialist" -> "#FFD60A"
                else -> "#FF2E93"
            }
            return Color.parseColor(modeHex)
        }
        val hex = when (prefs.getString("theme", "Galaxy")) {
            "Neon", "Galaxy", "Neon Purple" -> "#B58AFF"
            "Ocean", "Cyber Blue" -> "#55DDF5"
            "Dark" -> "#9A91B8"
            "Light", "Clean Light" -> "#8C83D8"
            "Custom" -> prefs.getString("custom_accent_hex", "#B58AFF") ?: "#B58AFF"
            else -> "#B58AFF"
        }
        return try { Color.parseColor(hex) } catch (_: IllegalArgumentException) { Color.parseColor("#B58AFF") }
    }

    private fun rounded(color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (attached) {
            try {
                if (expanded) windowManager.removeView(root) else windowManager.removeView(compactBubble)
            } catch (_: Exception) { }
            attached = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val KEY_ANALYSIS_ACTIVE = "analysis_session_active"
        const val ACTION_START_ANALYSIS = "com.gambitpulse.app.action.START_ANALYSIS"
        const val ACTION_QUIT_ANALYSIS = "com.gambitpulse.app.action.QUIT_ANALYSIS"
        const val ACTION_CAPTURE_STATUS = "com.gambitpulse.app.action.CAPTURE_STATUS"
        const val ACTION_HIDE_FOR_CAPTURE = "com.gambitpulse.app.action.HIDE_FOR_CAPTURE"
        const val ACTION_RESTORE_AFTER_CAPTURE = "com.gambitpulse.app.action.RESTORE_AFTER_CAPTURE"
        const val EXTRA_CHESS_APP_LABEL = "extra_chess_app_label"
        const val EXTRA_CAPTURE_STATUS = "extra_capture_status"
        const val ACTION_ENGINE_RESULT = "com.gambitpulse.app.action.ENGINE_RESULT"
        const val EXTRA_BEST_MOVE = "extra_best_move"
        const val EXTRA_ENGINE_DETAIL = "extra_engine_detail"
        const val EXTRA_ENGINE_SUCCESS = "extra_engine_success"
        const val EXTRA_ENEMY_REPLY = "extra_enemy_reply"
    }
}
