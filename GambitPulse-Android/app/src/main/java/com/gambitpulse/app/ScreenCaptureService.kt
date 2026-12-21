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
            try {
                val engine = Stockfish19Engine(applicationContext)
                val white = engine.analyze(
                    fen = "${position.piecePlacementFen} w - - 0 1",
                    depth = 8,
                    maxTimeMs = 3_000L
                )
                val black = engine.analyze(
                    fen = "${position.piecePlacementFen} b - - 0 1",
                    depth = 8,
                    maxTimeMs = 3_000L
                )
                fun move(report: AnalysisReport): String {
                    val best = report.bestMoveUci
                    return if (report.completed && !best.isNullOrBlank()) best else "unavailable"
                }
                fun score(report: com.gambitpulse.core.engine.AnalysisReport): String {
                    val line = report.variations.firstOrNull()
                    return line?.mateIn?.let { "M" + it }
                        ?: line?.scoreCentipawns?.let { String.format(java.util.Locale.US, "%.2f", it / 100.0) }
                        ?: "n/a"
                }
                val success = white.completed && black.completed &&
                    !white.bestMoveUci.isNullOrBlank() && !black.bestMoveUci.isNullOrBlank()
                val resultText = "White: ${move(white)}\nBlack: ${move(black)}"
                val detail = "Stockfish 19 • White eval ${score(white)} • Black eval ${score(black)}\nTurn and castling history aren't visible with certainty; these are conditional candidates."
                startService(Intent(this@ScreenCaptureService, FloatingBubbleService::class.java).apply {
                    action = FloatingBubbleService.ACTION_ENGINE_RESULT
                    putExtra(FloatingBubbleService.EXTRA_BEST_MOVE, resultText)
                    putExtra(FloatingBubbleService.EXTRA_ENGINE_DETAIL, detail)
                    putExtra(FloatingBubbleService.EXTRA_ENGINE_SUCCESS, success)
                })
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
