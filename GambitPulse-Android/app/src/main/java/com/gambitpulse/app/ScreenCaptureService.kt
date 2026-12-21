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
import com.gambitpulse.core.domain.AnalysisReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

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
    private val analysisScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastAnalyzedPlacement: String? = null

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
                                "Board recognized • ${result.occupiedSquares} pieces • confidence ${"%.2f".format(java.util.Locale.US, result.meanConfidence)} • analyzing with Stockfish…"
                            )
                            if (lastAnalyzedPlacement != result.piecePlacementFen) {
                                lastAnalyzedPlacement = result.piecePlacementFen
                                analyzeRecognizedPosition(result)
                            }
                        }
                        is BoardPositionDecoder.Result.Rejected -> sendOverlayStatus(result.reason)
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
            captureThread = HandlerThread("GambitPulseFrameWorker").also { it.start() }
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
                "GambitPulseScreenCapture",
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
     * Analyze the recognized pieces with both possible side-to-move values.
     * A screenshot alone cannot reliably reveal turn or castling history, so
     * the bubble labels these as conditional candidates and disables castling.
     */
    private fun analyzeRecognizedPosition(position: BoardPositionDecoder.Result.Accepted) {
        analysisScope.launch {
            val preferences = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
            val depth = preferences.getFloat("engine_depth", 8f).toInt().coerceIn(1, 18)
            val timeLimitMs = if (depth >= 9) 5_000L else null
            val engine = Stockfish19Engine(applicationContext)

            suspend fun analyzeSide(side: String): Pair<AnalysisReport?, String?> {
                return try {
                    val report = engine.analyze(
                        fen = "${position.piecePlacementFen} ${side} - - 0 1",
                        depth = depth,
                        maxTimeMs = timeLimitMs
                    )
                    report to null
                } catch (error: Exception) {
                    null to (error.message ?: error.javaClass.simpleName)
                }
            }

            try {
                sendOverlayStatus("Stockfish 19 • depth $depth • analyzing both possible turns…")
                val (white, whiteError) = analyzeSide("w")
                val (black, blackError) = analyzeSide("b")

                fun move(report: AnalysisReport?, error: String?): String = when {
                    report?.completed == true && !report.bestMoveUci.isNullOrBlank() -> report.bestMoveUci!!
                    error != null -> "error"
                    else -> "no legal move"
                }
                fun score(report: AnalysisReport?): String {
                    val line = report?.variations?.firstOrNull()
                    return line?.mateIn?.let { "M" + it }
                        ?: line?.scoreCentipawns?.let { String.format(java.util.Locale.US, "%.2f", it / 100.0) }
                        ?: "n/a"
                }
                fun detail(report: AnalysisReport?, error: String?): String =
                    error ?: if (report?.completed == true) {
                        "depth ${report.depth}, ${report.nodes} nodes"
                    } else {
                        report?.diagnostics?.firstOrNull() ?: "No legal move returned"
                    }

                val whiteWorks = white?.completed == true && !white.bestMoveUci.isNullOrBlank()
                val blackWorks = black?.completed == true && !black.bestMoveUci.isNullOrBlank()
                val success = whiteWorks || blackWorks
                val resultText = "White to move: ${move(white, whiteError)}\nBlack to move: ${move(black, blackError)}"
                val detailText = "Stockfish 19 • depth $depth\nWhite eval ${score(white)} • Black eval ${score(black)}\nWhite: ${detail(white, whiteError)}\nBlack: ${detail(black, blackError)}\nTurn and castling history cannot be inferred reliably from a screenshot."
                startService(Intent(this@ScreenCaptureService, FloatingBubbleService::class.java).apply {
                    action = FloatingBubbleService.ACTION_ENGINE_RESULT
                    putExtra(FloatingBubbleService.EXTRA_BEST_MOVE, resultText)
                    putExtra(FloatingBubbleService.EXTRA_ENGINE_DETAIL, detailText)
                    putExtra(FloatingBubbleService.EXTRA_ENGINE_SUCCESS, success)
                })
                if (!success) {
                    sendOverlayStatus("Stockfish did not return a legal move. Check the recognized board and engine diagnostics in the bubble.")
                }
            } catch (error: Exception) {
                sendOverlayStatus("Stockfish analysis failed: ${error.message ?: error.javaClass.simpleName}")
            }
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
                NotificationChannel(channelId, "GambitPulse screen capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("GambitPulse is reading the chessboard")
            .setContentText("Screen capture and board recognition are active.")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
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
