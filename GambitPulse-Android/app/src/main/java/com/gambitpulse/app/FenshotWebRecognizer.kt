package com.gambitpulse.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.Gravity
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Browser-hosted Fenshot ONNX recognizer.
 *
 * The JavaScript module, ONNX model and WASM runtime are fetched from public
 * package CDNs on first use. This is an online prototype integration; it does
 * not claim offline recognition. The WebView receives JPEG frames from the
 * user-consented MediaProjection service and returns FEN placement + 64 scores.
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
                    onStatus("Recognition model loaded • scanning for chessboard")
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
                    val scores = List(scoresJson.length()) { index -> scoresJson.getDouble(index).toFloat() }
                    val decoded = if (result.optBoolean("reliable", false) && result.optBoolean("plausible", false)) {
                        FenshotPlacementAdapter.decode(placement, scores)
                    } else {
                        BoardPositionDecoder.Result.Rejected("Board read is uncertain. Keep the board fully visible.")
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
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = WebViewClient()
        webView.addJavascriptInterface(bridge, "GambitBridge")
        webView.alpha = 0f
        windowManager.addView(webView, WindowManager.LayoutParams(
            2, 2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START })
        webView.loadDataWithBaseURL(
            "https://gambitpulse.local/",
            HTML,
            "text/html",
            "UTF-8",
            null
        )
        onStatus("Loading on-device chess recognition model…")
    }

    /** Submit a JPEG frame. Only one inference is allowed at a time. */
    fun scan(bitmap: Bitmap) {
        if (closed || scanInFlight) return
        val bytes = java.io.ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 78, stream)
            stream.toByteArray()
        }
        val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        main.post {
            if (closed) return@post
            if (!pageReady) {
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
try {
  const fenshot = await import("https://esm.sh/@scoriiu/fenshot@0.1.6?bundle&deps=onnxruntime-web@1.26.0");
  recognizer = fenshot.createRecognizer({ modelUrl: MODEL, wasmPaths: WASM });
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error("Model load timed out")), 45000);
    const poll = async () => {
      try {
        const warm = await fetch(MODEL, { method: "HEAD" });
        if (warm.ok) { clearTimeout(timer); resolve(); }
        else if (warm.status === 404) { clearTimeout(timer); reject(new Error("Fenshot model file returned HTTP 404")); }
        else setTimeout(poll, 700);
      } catch (_) { setTimeout(poll, 700); }
    };
    poll();
  });
  // warmUp starts the ONNX session load; the first scan awaits that same session.
  recognizer.warmUp();
  GambitBridge.onReady();
} catch (e) {
  GambitBridge.onFailure("Could not load Fenshot/ONNX assets. Check internet access: " + (e?.message || e));
}
window.gambitScan = async (base64) => {
  if (!recognizer || busy) return;
  busy = true;
  try {
    const raw = atob(base64);
    const bytes = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
    const blob = new Blob([bytes], { type: "image/jpeg" });
    const result = await recognizer.recognize(blob);
    if (!result) {
      GambitBridge.onResult(JSON.stringify({ found: false }));
    } else {
      GambitBridge.onResult(JSON.stringify({
        found: true,
        placement: result.placement,
        confidences: result.confidences,
        reliable: result.reliable,
        plausible: result.plausible
      }));
    }
  } catch (e) {
    GambitBridge.onFailure(e?.message || String(e));
  } finally {
    busy = false;
  }
};
</script></body></html>
"""
    }
}
