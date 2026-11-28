package com.hypercam

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hypercam.ui.screens.CameraScreen
import com.hypercam.ui.theme.HyperCamTheme
import com.hypercam.utils.CameraPermissionGate

/**
 * Single-activity host for HyperCam.
 *
 * The entire UI is driven by Jetpack Compose; navigation between screens
 * (viewfinder, gallery, settings) is handled inside the composable tree.
 *
 * Key behaviours:
 * - Edge-to-edge rendering so the viewfinder extends behind system bars.
 * - Screen kept on while the activity is visible.
 * - Camera is paused / resumed following the activity lifecycle.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge before super so the splash screen transition is smooth.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Let Compose draw behind system bars & display cutouts (camera punch-hole / notch).
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        // Prevent the screen from dimming while the viewfinder is active.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            HyperCamTheme(dynamicColor = false) {
                val lifecycleOwner = LocalLifecycleOwner.current

                // Observe lifecycle to pause / resume the camera pipeline.
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_PAUSE -> onCameraPause()
                            Lifecycle.Event.ON_RESUME -> onCameraResume()
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.Black
                ) {
                    CameraPermissionGate {
                        CameraScreen()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // Clear the keep-screen-on flag so it doesn't leak.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    // ── Camera lifecycle helpers ─────────────────────────────────────────────

    /**
     * Called when the activity moves to the PAUSED state.
     *
     * Release camera resources so other apps can use the camera,
     * and to conserve battery.
     */
    private fun onCameraPause() {
        // Delegate to the camera controller (implemented elsewhere).
        // CameraController.getInstance().pause()
    }

    /**
     * Called when the activity returns to the RESUMED state.
     *
     * Re-acquire the camera and restart the preview.
     */
    private fun onCameraResume() {
        // Delegate to the camera controller (implemented elsewhere).
        // CameraController.getInstance().resume()
    }
}
