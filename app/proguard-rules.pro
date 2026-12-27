# Keep TubeShield JS bridge methods accessible to WebView
-keepclassmembers class com.tubeshield.app.adblock.AdBlockBridge {
    @android.webkit.JavascriptInterface <methods>;
}
