package com.gambitpulse.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.Gravity
import android.view.WindowManager
import org.json.JSONObject

/**
 * Browser-hosted Fenshot ONNX recognizer.
 * The JS module, model and WASM runtime are downloaded from public CDNs.
 */
internal class FenshotWebRecognizer(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onPosition: (BoardPositionDecoder.Result) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val webView = WebView(context)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    @Volatile private var pageReady = false
    @Volatile private var scanInFlight = false
    @Volatile private var closed = false
    private var pendingFrame: String? = null

    private val bridge = object {
        @JavascriptInterface
        fun onReady() {
            main.post {
                if (!closed) {
                    pageReady = true
                    onStatus("Recognizer initialized • loading ONNX runtime on first scan")
                    pendingFrame?.let { frame ->
                        pendingFrame = null
                        scanJpegBase64(frame)
                    }
                }
            }
        }

        @JavascriptInterface
        fun onStatus(message: String) {
            main.post { if (!closed) onStatus(message.take(180)) }
        }

        @JavascriptInterface
        fun onResult(json: String) {
            main.post {
                scanInFlight = false
                if (closed) return@post
                try {
                    val result = JSONObject(json)
                    if (!result.optBoolean("found", false)) {
                        onStatus("BOARD_NOT_FOUND • no chessboard located in captured frame")
                        onPosition(BoardPositionDecoder.Result.Rejected("BOARD_NOT_FOUND • keep the complete chessboard visible"))
                        return@post
                    }
                    val placement = result.getString("placement")
                    val corners = result.optJSONObject("corners")
                    val frame = result.optJSONObject("frame")
                    val frameWidth = frame?.optDouble("width", 0.0)?.toFloat() ?: 0f
                    val frameHeight = frame?.optDouble("height", 0.0)?.toFloat() ?: 0f
                    val geometry = if (corners != null && frameWidth > 0f && frameHeight > 0f) {
                        BoardPositionDecoder.BoardGeometry(
                            left = (corners.optDouble("x0", 0.0) / frameWidth).toFloat(),
                            top = (corners.optDouble("y0", 0.0) / frameHeight).toFloat(),
                            right = (corners.optDouble("x1", 0.0) / frameWidth).toFloat(),
                            bottom = (corners.optDouble("y1", 0.0) / frameHeight).toFloat(),
                            blackAtBottom = result.optString("orientation", "white") == "black"
                        )
                    } else null
                    val meanConfidence = result.optDouble("meanConfidence", Double.NaN).toFloat()
                    val minConfidence = result.optDouble("minConfidence", Double.NaN).toFloat()
                    val reliable = result.optBoolean("reliable", false)
                    onStatus(
                        "FENSHOT_RESULT • reliable=" + reliable +
                            " • mean=" + "%.3f".format(java.util.Locale.US, meanConfidence) +
                            " • min=" + "%.3f".format(java.util.Locale.US, minConfidence) +
                            " • geometry=" + (geometry != null)
                    )
                    val decoded = if (reliable) {
                        FenshotPlacementAdapter.decode(
                            placement,
                            meanConfidence,
                            minConfidence,
                            geometry
                        )
                    } else {
                        BoardPositionDecoder.Result.Rejected(
                            "FENSHOT_UNRELIABLE • confidence gate rejected placement • mean=" +
                                "%.3f".format(java.util.Locale.US, meanConfidence) +
                                " • min=" + "%.3f".format(java.util.Locale.US, minConfidence)
                        )
                    }
                    if (decoded is BoardPositionDecoder.Result.Rejected) {
                        onStatus("BOARD_REJECTED • " + decoded.reason.take(150))
                    } else {
                        onStatus("BOARD_ACCEPTED • placement validated")
                    }
                    onPosition(decoded)
                } catch (error: Exception) {
                    onStatus("Recognition result error: ${error.message ?: "invalid result"}")
                    onPosition(BoardPositionDecoder.Result.Rejected("RESULT_PARSE_ERROR • " + (error.message ?: "invalid result").take(100)))
                } finally {
                    dispatchPendingFrame()
                }
            }
        }

        @JavascriptInterface
        fun onFailure(message: String) {
            main.post {
                scanInFlight = false
                if (!closed) {
                    onPosition(BoardPositionDecoder.Result.Rejected("RECOGNITION_FAILURE • " + message.take(100)))
                    onStatus("Recognition error: " + message.take(140))
                }
                dispatchPendingFrame()
            }
        }
    }

    init {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (!closed) {
                    onStatus("Web JS ${message.messageLevel()}: ${message.message().take(130)}")
                }
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (!closed) {
                    onStatus(
                        "Web resource error ${error.errorCode}: ${error.description}".take(180)
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                response: android.webkit.WebResourceResponse
            ) {
                if (!closed && response.statusCode >= 400) {
                    onStatus("HTTP ${response.statusCode} loading ${request.url.host ?: "resource"}")
                }
            }
        }
        webView.addJavascriptInterface(bridge, "GambitBridge")
        webView.alpha = 0f
        windowManager.addView(
            webView,
            WindowManager.LayoutParams(
                2, 2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
        )
        webView.loadDataWithBaseURL(
            "https://gambitpulse.local/",
            HTML,
            "text/html",
            "UTF-8",
            null
        )
        onStatus("Loading Fenshot JavaScript module…")
    }

    /** Submit a JPEG frame. Keep the newest frame until the JS module is ready. */
    fun scan(bitmap: Bitmap) {
        if (closed) return
        val bytes = java.io.ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 78, stream)
            stream.toByteArray()
        }
        val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        main.post {
            if (closed) return@post
            if (!pageReady || scanInFlight) {
                pendingFrame = encoded
            } else {
                scanJpegBase64(encoded)
            }
        }
    }

    private fun scanJpegBase64(encoded: String) {
        if (closed || scanInFlight || !pageReady) return
        scanInFlight = true
        val safe = JSONObject.quote(encoded)
        webView.evaluateJavascript("window.gambitScan($safe);", null)
    }

    /** Process the newest frame queued while the previous ONNX inference was busy. */
    private fun dispatchPendingFrame() {
        if (closed || scanInFlight || !pageReady) return
        val next = pendingFrame ?: return
        pendingFrame = null
        scanJpegBase64(next)
    }

    fun close() {
        closed = true
        pageReady = false
        scanInFlight = false
        pendingFrame = null
        main.post {
            webView.removeJavascriptInterface("GambitBridge")
            webView.stopLoading()
            try { windowManager.removeView(webView) } catch (_: Exception) { }
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    private companion object {
        private const val HTML = """
<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body><script type="module">
let recognizer = null;
let fenshotModule = null;
let busy = false;
let modelReady = false;
const MODEL = "https://cdn.jsdelivr.net/npm/@scoriiu/fenshot@0.1.6/model/chess-tiles-v2.onnx";
const WASM = "https://cdn.jsdelivr.net/npm/onnxruntime-web@1.26.0/dist/";

window.onerror = (message, source, line, column, error) => {
  try {
    GambitBridge.onFailure("window.onerror: " + message + " at " + line + ":" + column);
  } catch (_) {}
};
window.addEventListener("unhandledrejection", event => {
  try {
    const reason = event.reason;
    GambitBridge.onFailure(
      "Unhandled promise rejection: " + (reason && reason.message ? reason.message : String(reason))
    );
  } catch (_) {}
});

const withTimeout = (promise, label, milliseconds) => Promise.race([
  promise,
  new Promise((_, reject) => setTimeout(
    () => reject(new Error(label + " timed out after " + milliseconds + "ms")),
    milliseconds
  ))
]);

window.gambitScan = async (base64) => {
  if (!recognizer || busy) return;
  busy = true;
  GambitBridge.onStatus("Recognizing current screen frame…");
  try {
    const raw = atob(base64);
    const bytes = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
    const blob = new Blob([bytes], { type: "image/jpeg" });
    // The first recognize() call loads ONNX Runtime and the model session.
    // Allow a longer cold-start window; later frames use a shorter inference timeout.
    const result = await withTimeout(
      recognizer.recognize(blob),
      modelReady ? "Fenshot inference" : "Fenshot first model load and inference",
      modelReady ? 12000 : 60000
    );
    modelReady = true;
    if (!result) {
      GambitBridge.onStatus("No chessboard detected in this frame • retrying");
      GambitBridge.onResult(JSON.stringify({ found: false }));
    } else {
      const resolved = fenshotModule.resolveOrientation(result.placement);
      GambitBridge.onResult(JSON.stringify({
        found: true,
        placement: resolved.placement,
        orientation: resolved.orientation,
        corners: result.corners,
        frame: result.frame,
        meanConfidence: result.meanConfidence,
        minConfidence: result.minConfidence,
        reliable: result.reliable
      }));
    }
  } catch (e) {
    GambitBridge.onFailure(e && e.message ? e.message : String(e));
  } finally {
    busy = false;
  }
};

async function initializeRecognizer() {
  const delays = [0, 1500, 4000];
  let lastError = null;
  for (let attempt = 0; attempt < delays.length; attempt++) {
    if (delays[attempt] > 0) {
      await new Promise(resolve => setTimeout(resolve, delays[attempt]));
    }
    try {
      GambitBridge.onStatus("Loading Fenshot recognizer (attempt " + (attempt + 1) + "/" + delays.length + ")…");
      fenshotModule = await withTimeout(
        import("https://esm.sh/@scoriiu/fenshot@0.1.6?bundle&deps=onnxruntime-web@1.26.0"),
        "Fenshot module import",
        30000
      );
      if (typeof fenshotModule.createRecognizer !== "function") {
        throw new Error("Fenshot module did not export createRecognizer");
      }
      recognizer = fenshotModule.createRecognizer({ modelUrl: MODEL, wasmPaths: WASM });
      // Fenshot warmUp() returns void and starts loading in the background.
      // Awaiting it does not await model readiness. The first recognize() call
      // performs the real ONNX Runtime/session load, so report that honestly.
      recognizer.warmUp();
      GambitBridge.onStatus("Recognizer module ready • ONNX model loads during first board scan");
      GambitBridge.onReady();
      return;
    } catch (error) {
      lastError = error;
      recognizer = null;
      GambitBridge.onStatus("Recognizer initialization attempt " + (attempt + 1) + " failed; retrying…");
    }
  }
  GambitBridge.onFailure("Recognizer initialization failed after retries: " +
    (lastError && lastError.message ? lastError.message : String(lastError)));
}
initializeRecognizer();
</script></body></html>
"""
    }
}
