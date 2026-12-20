# Keep methods exposed to JavaScript through WebView.addJavascriptInterface.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep the bridge host and its members available to WebView reflection.
-keep class com.gambitpulse.app.FenshotWebRecognizer { *; }
