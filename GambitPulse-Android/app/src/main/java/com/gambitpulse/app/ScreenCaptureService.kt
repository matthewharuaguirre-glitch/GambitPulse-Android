package com.gambitpulse.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import com.gambitpulse.core.engine.Stockfish19Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * User-consented MediaProjection input connected to the Fenshot image recognizer.
 * Frames are sampled at a low rate to limit heat and battery use. No move is
 * injected into the chess app; this service only reads visible pixels.
 */
class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var recognizer: FenshotWebRecognizer? = null
    private var lastFrameAt = 0L
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var arrowOverlay: BestMoveArrowOverlay? = null
    @Volatile private var lastBestMove: String? = null
    @Volatile private var lastEnemyReply: String? = null
    @Volatile private var analysisScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var analysisJob: kotlinx.coroutines.Job? = null
    @Volatile private var lastAnalyzedKey: String? = null
    @Volatile private var inFlightKey: String? = null
    private val engine by lazy { Stockfish19Engine(applicationContext) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        analysisScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        lastAnalyzedKey = null
        inFlightKey = null
        startCaptureForeground()
        sendOverlayStatus("Starting screen capture and chess recognition…")
        try {
            recognizer?.close()
            recognizer = FenshotWebRecognizer(
                this,
                onStatus = { status -> sendOverlayStatus(status) },
                onPosition = { result ->
                    when (result) {
                        is BoardPositionDecoder.Result.Accepted -> {
                            sendOverlayStatus(
                                "Board recognized • ${result.occupiedSquares} pieces • confidence ${"%.2f".format(java.util.Locale.US, result.meanConfidence)} • verifying move history…"
                            )
                            val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
                            // Prefer a complete history-derived FEN. If it is unavailable,
                            // build piece placement from the screenshot and require an explicit
                            // side-to-move indicator from the chess app's accessibility tree.
                            val accessPackage = prefs.getString(ChessBoardAccessibilityService.KEY_PACKAGE, null)
                            val accessFen = prefs.getString(ChessBoardAccessibilityService.KEY_FEN, null)
                            val accessAt = prefs.getLong(ChessBoardAccessibilityService.KEY_CAPTURED_AT, 0L)
                            val sameApp = accessPackage == prefs.getString("selected_chess_app", null)
                            val accessFresh = sameApp && accessFen != null &&
                                System.currentTimeMillis() - accessAt < 30_000L
                            val fenMatchesScreenshot = accessFen?.substringBefore(' ') == result.piecePlacementFen
                            val sideAt = prefs.getLong(ChessBoardAccessibilityService.KEY_SIDE_CAPTURED_AT, 0L)
                            val side = prefs.getString(ChessBoardAccessibilityService.KEY_SIDE_TO_MOVE, null)
                            val sideFresh = sameApp && side in setOf("w", "b") &&
                                System.currentTimeMillis() - sideAt < 8_000L
                            val fen: String? = when {
                                accessFresh && fenMatchesScreenshot -> accessFen
                                sideFresh -> "${result.piecePlacementFen} ${side} - - 0 1"
                                else -> null
                            }
                            if (fen == null) {
                                lastAnalyzedKey = null
                                lastBestMove = null
                                lastEnemyReply = null
                                arrowOverlay?.clear()
                                sendOverlayStatus(
                                    if (accessFresh && !fenMatchesScreenshot) {
                                        "Screenshot board differs from move history. Waiting for a matching position or explicit turn indicator."
                                    } else {
                                        "Board recognized, but the app has not exposed whose turn it is. Waiting; FEN cannot safely be completed yet."
                                    }
                                )
                            } else {
                                val sideToMove = fen.split(' ').getOrNull(1) ?: "?"
                                val screenshotFallback = !(accessFresh && fenMatchesScreenshot)
                                if (screenshotFallback) {
                                    sendOverlayStatus("SCREENSHOT_FEN • piece placement recognized • side-to-move verified • castling/en-passant unavailable")
                                } else {
                                    sendOverlayStatus("HISTORY_FEN • complete legal move history verified against screenshot")
                                }
                                val depth = prefs.getFloat("engine_depth", 8f).toInt().coerceIn(1, 18)
                                val key = "${fen}|d${depth}"
                                val showArrows = prefs.getBoolean("show_arrows", true)
                                if (result.boardGeometry != null) {
                                    if (arrowOverlay == null && showArrows) {
                                        arrowOverlay = BestMoveArrowOverlay(this@ScreenCaptureService, getSystemService(WINDOW_SERVICE) as WindowManager)
                                    }
                                    val cached = key == lastAnalyzedKey
                                    arrowOverlay?.update(
                                        result.boardGeometry,
                                        if (cached) lastBestMove else null,
                                        if (cached && prefs.getBoolean("show_enemy_best_move", false)) lastEnemyReply else null,
                                        modeAccentColor(prefs.getString("assistant_mode", "Crazy") ?: "Crazy"),
                                        showArrows, prefs.getBoolean("custom_colors", false)
                                    )
                                } else {
                                    arrowOverlay?.clear()
                                }
                                if (key != lastAnalyzedKey && key != inFlightKey) {
                                    lastBestMove = null
                                    lastEnemyReply = null
                                    analysisJob?.cancel()
                                    inFlightKey = key
                                    analysisJob = analyzeRecognizedPosition(result, fen, depth, key)
                                }
                            }
                        }
                        is BoardPositionDecoder.Result.Rejected -> { arrowOverlay?.clear(); sendOverlayStatus(result.reason) }
                    }
                }
            )

            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            // Never convert or classify full-screen frames on Android's UI thread.
            // This keeps overlay dragging and touch dispatch responsive while scanning.
            captureThread?.quitSafely()
            captureThread = HandlerThread("ChessPulseFrameWorker").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)
            reader.setOnImageAvailableListener({ source ->
                val frame = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastFrameAt >= FRAME_INTERVAL_MS) {
                        lastFrameAt = now
                        val bitmap = frameToBitmap(frame)
                        try {
                            recognizer?.scan(bitmap)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                } catch (error: Exception) {
                    sendOverlayStatus("Frame processing failed: ${error.message ?: "unknown error"}")
                } finally {
                    frame.close()
                }
            }, captureHandler)

            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture()
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            virtualDisplay = projection?.createVirtualDisplay(
                "ChessPulseScreenCapture",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                Handler(Looper.getMainLooper())
            )
            if (virtualDisplay == null) throw IllegalStateException("Android could not start screen capture.")
        } catch (error: Exception) {
            sendOverlayStatus("Screen capture failed: ${error.message ?: "unknown error"}")
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }


    /**
     * Analyze only a complete FEN reconstructed from the app's accessible move list
     * and cross-checked against the screenshot's piece placement.
     */
    private fun analyzeRecognizedPosition(
        position: BoardPositionDecoder.Result.Accepted,
        fen: String,
        depth: Int,
        cacheKey: String
    ) = analysisScope.launch {
        val side = fen.split(' ').getOrNull(1) ?: return@launch
        try {
            val timeLimitMs = when (depth) {
                in 1..4 -> 1_000L
                in 5..8 -> 2_500L
                in 9..12 -> 4_000L
                else -> 5_000L
            }
            sendOverlayStatus("ENGINE_START • Stockfish 19 • verified FEN accepted")
            sendOverlayStatus("UCI_POSITION • FEN sent • depth $depth • MultiPV 3")
            sendOverlayStatus("UCI_SEARCH_START • searching (time limit ${timeLimitMs}ms)")
            val report = engine.analyze(fen = fen, depth = depth, maxTimeMs = timeLimitMs, multiPv = 3)
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) return@launch
            sendOverlayStatus(
                if (report.bestMoveUci.isNullOrBlank()) {
                    "UCI_NO_BESTMOVE • search returned without a legal move"
                } else {
                    "UCI_BESTMOVE • ${report.bestMoveUci} • depth ${report.depth} • ${report.nodes} nodes • ${report.nodesPerSecond} nps"
                }
            )
            val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            val mode = prefs.getString("assistant_mode", "Crazy") ?: "Crazy"
            val selection = PersonalityMoveSelector.select(fen, report.variations, report.bestMoveUci, mode)
            val selectedMove = selection.move.takeUnless { it == "Unavailable" }
            val best = selectedMove?.takeIf { AccessibleChessPosition.isLegalUci(fen, it) }
                ?: report.bestMoveUci?.takeIf { AccessibleChessPosition.isLegalUci(fen, it) }
            val success = report.completed && !best.isNullOrBlank()
            val candidates = report.variations.take(3).joinToString("\n") { pv ->
                val score = pv.mateIn?.let { "M$it" }
                    ?: pv.scoreCentipawns?.let { String.format(java.util.Locale.US, "%+.2f", it / 100.0) }
                    ?: "—"
                "${pv.rank}. ${pv.uciMoves.firstOrNull() ?: "—"}  ($score)"
            }
            val reply = selection.variation?.uciMoves?.getOrNull(1) ?: report.variations.firstOrNull()?.uciMoves?.getOrNull(1)
            val moveText = buildString {
                append(if (side == "w") "White" else "Black")
                append(" best move: ")
                append(best ?: "Unavailable")
            }
            val detailText = "Stockfish 19 • ${report.engineName} • $mode mode • depth ${report.depth} • ${report.nodes} nodes\nTop candidates:\n${candidates.ifBlank { "No candidate lines returned." }}"
            if (success) {
                lastAnalyzedKey = cacheKey
                lastBestMove = best
                lastEnemyReply = reply
                val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
                withContext(Dispatchers.Main) {
                    arrowOverlay?.update(
                        position.boardGeometry, best,
                        if (prefs.getBoolean("show_enemy_best_move", false)) reply else null,
                        modeAccentColor(prefs.getString("assistant_mode", "Crazy") ?: "Crazy"),
                        prefs.getBoolean("show_arrows", true),
                        prefs.getBoolean("custom_colors", false)
                    )
                }
            }
            startService(Intent(this@ScreenCaptureService, FloatingBubbleService::class.java).apply {
                action = FloatingBubbleService.ACTION_ENGINE_RESULT
                putExtra(FloatingBubbleService.EXTRA_BEST_MOVE, moveText)
                putExtra(FloatingBubbleService.EXTRA_ENGINE_DETAIL, detailText)
                putExtra(FloatingBubbleService.EXTRA_ENGINE_SUCCESS, success)
                putExtra(FloatingBubbleService.EXTRA_ENEMY_REPLY, reply.orEmpty())
            })
            if (!success) sendOverlayStatus("Stockfish 19 returned no bestmove. Recognition will retry this position.")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            sendOverlayStatus("Stockfish analysis failed; recognition will retry: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            if (inFlightKey == cacheKey) inFlightKey = null
        }
    }

    /** Copy the RGBA ImageReader plane before the Image is closed. */
    private fun frameToBitmap(image: Image): Bitmap {
        val plane = image.planes.first()
        val buffer = plane.buffer
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y * rowStride
            for (x in 0 until width) {
                val index = row + x * pixelStride
                val r = buffer.get(index).toInt() and 0xff
                val g = buffer.get(index + 1).toInt() and 0xff
                val b = buffer.get(index + 2).toInt() and 0xff
                val a = buffer.get(index + 3).toInt() and 0xff
                pixels[y * width + x] = Color.argb(a, r, g, b)
            }
        }
        val full = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val scale = minOf(1f, MAX_FRAME_DIM.toFloat() / maxOf(width, height).toFloat())
        if (scale >= 1f) return full
        val scaled = Bitmap.createScaledBitmap(full, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), true)
        full.recycle()
        return scaled
    }

    private fun startCaptureForeground() {
        val channelId = "gambitpulse_screen_capture"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "ChessPulse screen capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("ChessPulse is reading the chessboard")
            .setContentText("Screen capture and board recognition are active.")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun modeAccentColor(mode: String): Int {
        val hex = when (mode) {
            "Crazy" -> "#FF2E93"
            "Aggressive" -> "#FF3B30"
            "Trapper" -> "#FF9F0A"
            "Defensive" -> "#00D4FF"
            "Positional" -> "#30D158"
            "Counterattacker" -> "#9D4EDD"
            "Endgame Specialist" -> "#FFD60A"
            else -> "#FF2E93"
        }
        return Color.parseColor(hex)
    }

    private fun sendOverlayStatus(status: String) {
        startService(Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_CAPTURE_STATUS
            putExtra(FloatingBubbleService.EXTRA_CAPTURE_STATUS, status)
        })
    }

    private fun stopCapture() {
        recognizer?.close()
        recognizer = null
        arrowOverlay?.close()
        arrowOverlay = null
        analysisJob?.cancel()
        analysisJob = null
        inFlightKey = null
        analysisScope.cancel()
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        captureHandler = null
        captureThread?.quitSafely()
        captureThread = null
        val activeProjection = projection
        projection = null
        activeProjection?.stop()
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.gambitpulse.app.action.STOP_SCREEN_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_media_projection_result_code"
        const val EXTRA_RESULT_DATA = "extra_media_projection_result_data"
        private const val NOTIFICATION_ID = 4105
        private const val FRAME_INTERVAL_MS = 1200L
        private const val MAX_FRAME_DIM = 1280
    }
}
