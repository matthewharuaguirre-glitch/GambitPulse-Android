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
import android.graphics.Color
import android.util.TypedValue

/**
 * Phase 4 floating assistant shell.
 * The mode picker is intentionally hosted only inside this overlay.
 * Live board reading and Stockfish-driven actions are Phase 5 work.
 */
class FloatingBubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var bubble: TextView
    private lateinit var panel: LinearLayout
    private lateinit var params: WindowManager.LayoutParams
    private var expanded = false
    private var attached = false
    private var selectedMode = "Best Move"
    private var selectedChessAppLabel = "Selected chess app"
    private var filipino = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        filipino = prefs.getString("language", "en") == "fil"
        buildOverlay()
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(180)
        }
        windowManager.addView(root, params)
        attached = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_ANALYSIS) {
            selectedChessAppLabel = intent.getStringExtra(EXTRA_CHESS_APP_LABEL) ?: "Selected chess app"
            if (::panel.isInitialized) refreshPanelHeader()
        }
        return START_NOT_STICKY
    }

    private fun refreshPanelHeader() {
        val appLine = panel.getChildAt(1) as? TextView
        appLine?.text = (if (filipino) "App: " else "Target: ") + selectedChessAppLabel + "\n" + (if (filipino) "Hindi pa konektado ang board reading." else "Board reading is not connected yet.")
    }

    private fun buildOverlay() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val accent = accentColor()
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#24163F"), Color.parseColor("#111A31"), Color.parseColor("#0D1728"))
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), accent)
            }
            elevation = dp(26).toFloat()
            visibility = View.GONE
        }

        val heading = label("♟  GAMBITPULSE", 17f, "#F2EAFE", true)
        panel.addView(heading)
        panel.addView(label("NEON CHESS COMPANION", 9f, "#B18CFF", true).apply {
            setPadding(0, 0, 0, dp(6))
        })
        panel.addView(label((if (filipino) "App: " else "Target: ") + selectedChessAppLabel + "\n" + (if (filipino) "Hindi pa konektado ang board reading." else "Waiting for board reading integration."), 12f, "#B9C0D0", false).apply {
            setPadding(0, dp(4), 0, dp(8))
        })

        listOf("Best Move", "Explain", "Practice").forEach { mode ->
            val option = label(modeLabel(mode), 14f, "#FFFFFF", true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    if (mode == selectedMode)
                        intArrayOf(Color.parseColor("#493078"), Color.parseColor("#252044"))
                    else
                        intArrayOf(Color.parseColor("#202039"), Color.parseColor("#182338"))
                ).apply {
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), if (mode == selectedMode) accentColor() else Color.parseColor("#554D426F"))
                }
                setOnClickListener {
                    selectedMode = mode
                    refreshModeOptions()
                }
            }
            panel.addView(option, LinearLayout.LayoutParams(dp(190), dp(42)).apply {
                bottomMargin = dp(6)
            })
        }
        panel.addView(label(
            if (filipino) "Hindi pa aktibo ang live board reading at move arrows." else "Live board reading and move arrows are not connected yet.",
            11f, "#B9C0D0", false
        ).apply { setPadding(0, dp(5), 0, 0) })

        val stopButton = label(if (filipino) "Ihinto ang GambitPulse" else "Stop GambitPulse", 13f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded("#8B3038", 12).apply { setStroke(dp(1), Color.parseColor("#D65C68")) }
            setOnClickListener { stopSelf() }
        }
        panel.addView(stopButton, LinearLayout.LayoutParams(dp(190), dp(42)).apply {
            topMargin = dp(10)
        })

        bubble = label("♟", 25f, "#FFFFFF", true).apply {
            gravity = Gravity.CENTER
            val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            val shapeChoice = prefs.getString("bubble_shape", "Circle")
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accentColor(), darkAccentColor())
            ).apply {
                shape = if (shapeChoice == "Rounded") GradientDrawable.RECTANGLE else GradientDrawable.OVAL
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), accentColor())
            }
            elevation = dp(14).toFloat()
            setOnTouchListener(dragListener)
        }

        root.addView(panel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        val bubbleSize = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            .getFloat("bubble_size", 58f).toInt().coerceIn(48, 76)
        root.addView(bubble, LinearLayout.LayoutParams(dp(bubbleSize), dp(bubbleSize)))
    }

    private fun refreshModeOptions() {
        val modes = listOf("Best Move", "Explain", "Practice")
        for (index in modes.indices) {
            val option = panel.getChildAt(index + 2) as? TextView ?: continue
            option.text = modeLabel(modes[index])
            option.background = rounded(
                if (modes[index] == selectedMode) "#493078" else "#202039", 14
            ).apply {
                setStroke(dp(1), if (modes[index] == selectedMode) accentColor() else Color.parseColor("#554D426F"))
            }
        }
    }

    private fun modeLabel(mode: String): String = if (!filipino) mode else when (mode) {
        "Best Move" -> "Pinakamahusay na Galaw"
        "Explain" -> "Ipaliwanag"
        "Practice" -> "Magsanay"
        else -> mode
    }

    private val dragListener = View.OnTouchListener { view, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                view.tag = floatArrayOf(event.rawX, event.rawY, params.x.toFloat(), params.y.toFloat())
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val start = view.tag as? FloatArray ?: return@OnTouchListener true
                val dx = event.rawX - start[0]
                val dy = event.rawY - start[1]
                params.x = (start[2] + dx).toInt().coerceAtLeast(0)
                params.y = (start[3] + dy).toInt().coerceAtLeast(0)
                if (attached) windowManager.updateViewLayout(root, params)
                true
            }
            MotionEvent.ACTION_UP -> {
                val start = view.tag as? FloatArray
                if (start != null &&
                    kotlin.math.abs(event.rawX - start[0]) < dp(8) &&
                    kotlin.math.abs(event.rawY - start[1]) < dp(8)
                ) {
                    expanded = !expanded
                    panel.visibility = if (expanded) View.VISIBLE else View.GONE
                    if (attached) windowManager.updateViewLayout(root, params)
                }
                true
            }
            else -> true
        }
    }

    private fun label(text: String, size: Float, color: String, bold: Boolean) =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(Color.parseColor(color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun accentColor(): Int {
        val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        val hex = when (prefs.getString("theme", "Neon Purple")) {
            "Neon Purple" -> "#B18CFF"
            "Cyber Blue" -> "#48C9FF"
            "Crimson Red" -> "#FF5368"
            "Gold" -> "#F5C451"
            "Clean Light" -> "#2876D2"
            "Custom" -> prefs.getString("custom_accent_hex", "#45D483") ?: "#45D483"
            else -> "#B18CFF"
        }
        return try { Color.parseColor(hex) } catch (_: IllegalArgumentException) { Color.parseColor("#45D483") }
    }

    private fun darkAccentColor(): Int {
        val hex = when (getSharedPreferences("gambitpulse_settings", MODE_PRIVATE).getString("theme", "Neon Green")) {
            "Neon Purple" -> "#54358F"
            "Cyber Blue" -> "#145477"
            "Crimson Red" -> "#762A39"
            "Gold" -> "#765A20"
            "Clean Light" -> "#174B91"
            else -> "#54358F"
        }
        return Color.parseColor(hex)
    }

    private fun rounded(color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (attached) {
            windowManager.removeView(root)
            attached = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START_ANALYSIS = "com.gambitpulse.app.action.START_ANALYSIS"
        const val EXTRA_CHESS_APP_LABEL = "extra_chess_app_label"
    }
}
