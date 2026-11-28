package com.hypercam

import android.app.Application
import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.StrictMode
import android.util.Log



/**
 * Application class for HyperCam.
 *
 * Responsibilities:
 * - Holds a process-wide [Context] reference via [appContext].
 * - Enables [StrictMode] in debug builds to catch accidental disk / network
 *   access on the main thread early.
 * - Pre-warms the [CameraManager] so the first camera open is faster.
 */
class HyperCamApp : Application() {

    companion object {
        private const val TAG = "HyperCamApp"

        @Volatile
        private lateinit var instance: HyperCamApp

        /**
         * Process-scoped application [Context].
         *
         * Safe to call from anywhere after [onCreate] has run.
         */
        val appContext: Context
            get() = instance.applicationContext

        /**
         * Lazily-cached [CameraManager] obtained from [appContext].
         */
        val cameraManager: CameraManager by lazy {
            appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        initLogging()
        if (BuildConfig.DEBUG) {
            enableStrictMode()
        }
        preWarmCameraManager()
    }

    // ── Logging ──────────────────────────────────────────────────────────────

    private fun initLogging() {
        Log.i(TAG, buildString {
            append("HyperCam starting — ")
            append("SDK ${Build.VERSION.SDK_INT}, ")
            append("device ${Build.MANUFACTURER} ${Build.MODEL}")
        })
        // In a production app this is where you would initialise Timber,
        // Firebase Crashlytics, or any other logging / crash-reporting SDK.
    }

    // ── StrictMode ───────────────────────────────────────────────────────────

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .penaltyFlashScreen()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedSqlLiteObjects()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detectContentUriWithoutPermission()
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        detectCredentialProtectedWhileLocked()
                    }
                }
                .penaltyLog()
                .build()
        )
        Log.d(TAG, "StrictMode enabled (debug build)")
    }

    // ── Camera pre-warm ──────────────────────────────────────────────────────

    /**
     * Eagerly resolve the [CameraManager] and enumerate camera IDs so that
     * the HAL driver is loaded before the user reaches the viewfinder.
     */
    private fun preWarmCameraManager() {
        try {
            val ids = cameraManager.cameraIdList
            Log.i(TAG, "Camera pre-warm complete — ${ids.size} camera(s) found: ${ids.joinToString()}")
        } catch (e: Exception) {
            Log.e(TAG, "Camera pre-warm failed", e)
        }
    }
}
