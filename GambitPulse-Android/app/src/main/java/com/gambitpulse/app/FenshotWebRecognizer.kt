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
                        onStatus("Recognition active • no chessboard found yet")
                        return@post
                    }
                    val placement = result.getString("placement")
                    val scoresJson = result.getJSONArray("confidences")
                    val scores = List(scoresJson.length()) { index ->
                        scoresJson.getDouble(index).toFloat()
                    }
                    val decoded = if (
                        result.optBoolean("reliable", false) &&
                        result.optBoolean("plausible", false)
                    ) {
                        FenshotPlacementAdapter.decode(placement, scores)
                    } else {
                        BoardPositionDecoder.Result.Rejected(
                            "Board read is uncertain. Keep the full board visible."
                        )
                    }
                    onPosition(decoded)
                } catch (error: Exception) {
                    onStatus("Recognition result error: ${error.message ?: "invalid result"}")
                }
            }
        }

        @JavascriptInterface
        fun onFailure(message: String) {
            main.post {
                scanInFlight = false
                if (!closed) onStatus("Recognition error: ${message.take(140)}")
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
let busy = false;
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
    const result = await withTimeout(recognizer.recognize(blob), "Fenshot inference", 60000);
    if (!result) {
      GambitBridge.onResult(JSON.stringify({ found: false }));
    } else {
      GambitBridge.onResult(JSON.stringify({
        found: true,
        placement: fenshot.resolveOrientation(result.placement).placement,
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

try {
  GambitBridge.onStatus("Downloading Fenshot JavaScript module…");
  const fenshot = await withTimeout(
    import("https://esm.sh/@scoriiu/fenshot@0.1.6?bundle&deps=onnxruntime-web@1.26.0"),
    "Fenshot module import",
    30000
  );
  if (typeof fenshot.createRecognizer !== "function") {
    throw new Error("Fenshot module did not export createRecognizer");
  }
  GambitBridge.onStatus("Fenshot module loaded • preparing recognizer…");
  recognizer = fenshot.createRecognizer({ modelUrl: MODEL, wasmPaths: WASM });
  // Fenshot warmUp() intentionally swallows its own failures. The first
  // recognize() call below is authoritative and reports runtime/model errors.
  recognizer.warmUp();
  GambitBridge.onReady();
} catch (e) {
  GambitBridge.onFailure("Recognizer initialization failed: " +
    (e && e.message ? e.message : String(e)));
}
</script></body></html>
"""
    }
}
