# HyperCam ProGuard Rules
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}

# Keep Camera2 callbacks
-keep class com.hypercam.camera.** { *; }
-keep class com.hypercam.processing.** { *; }

# Keep JNI native methods
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep data classes
-keepclassmembers class com.hypercam.camera.CameraConfig* { *; }
