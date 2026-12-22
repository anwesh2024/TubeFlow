# Keep TubeFlow JavaScript bridge methods
-keepclassmembers class com.tubeflow.app.bridge.TubeFlowBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep youtubedl-android and Jackson models
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
