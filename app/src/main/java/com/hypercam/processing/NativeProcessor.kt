package com.hypercam.processing

import android.graphics.Bitmap
import android.util.Log

/**
 * JNI bridge to `libhypercam-native.so` for high-speed C++ image processing.
 * Gracefully falls back if the native library is unavailable on a given ABI.
 */
object NativeProcessor {

    private const val TAG = "NativeProcessor"

    var isLoaded: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("hypercam-native")
            isLoaded = true
            Log.i(TAG, "hypercam-native loaded successfully")
        } catch (e: UnsatisfiedLinkError) {
            isLoaded = false
            Log.w(TAG, "Native library not available, using Kotlin fallback", e)
        }
    }

    external fun nativeApplyLut(bitmap: Bitmap, lutData: FloatArray, lutSize: Int)

    external fun nativeProcessImage(
        bitmap: Bitmap,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        sharpness: Float,
        noiseReduction: Float
    )

    external fun nativeApplyLeicaLook(bitmap: Bitmap, lookType: Int)

    external fun nativeComputeEdgeMap(srcBitmap: Bitmap, dstBitmap: Bitmap, threshold: Float)

    external fun nativeBlendFrames(bitmaps: Array<Bitmap>, output: Bitmap)

    fun applyLutSafe(bitmap: Bitmap, lutData: FloatArray, lutSize: Int): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplyLut(bitmap, lutData, lutSize)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplyLut failed", e)
            false
        }
    }

    fun processImageSafe(
        bitmap: Bitmap,
        brightness: Float = 0f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        sharpness: Float = 0.25f,
        noiseReduction: Float = 0.2f
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeProcessImage(bitmap, brightness, contrast, saturation, sharpness, noiseReduction)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeProcessImage failed", e)
            false
        }
    }

    fun applyLeicaLookSafe(bitmap: Bitmap, lookType: Int): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplyLeicaLook(bitmap, lookType)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplyLeicaLook failed", e)
            false
        }
    }

    fun computeEdgeMapSafe(src: Bitmap, dst: Bitmap, threshold: Float): Boolean {
        if (!isLoaded) return false
        return try {
            nativeComputeEdgeMap(src, dst, threshold)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeComputeEdgeMap failed", e)
            false
        }
    }

    fun blendFramesSafe(frames: Array<Bitmap>, output: Bitmap): Boolean {
        if (!isLoaded || frames.isEmpty()) return false
        return try {
            nativeBlendFrames(frames, output)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeBlendFrames failed", e)
            false
        }
    }
}
