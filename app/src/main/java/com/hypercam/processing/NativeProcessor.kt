package com.hypercam.processing

import android.graphics.Bitmap
import android.util.Log
import java.nio.ByteBuffer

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

    external fun nativeYuv420ToRgba(
        yBuffer: ByteBuffer,
        uBuffer: ByteBuffer,
        vBuffer: ByteBuffer,
        yOffset: Int,
        uOffset: Int,
        vOffset: Int,
        yStride: Int,
        uStride: Int,
        vStride: Int,
        uPixelStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        outBitmap: Bitmap
    )

    external fun nativeTemporalSpatialDenoise(
        bitmaps: Array<Bitmap>,
        output: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    )

    external fun nativeDenoiseYCbCr(
        bitmap: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    )

    external fun nativeApplyHyperOsToneAndColor(
        bitmap: Bitmap,
        hdrStrength: Float,
        contrast: Float,
        saturation: Float,
        clarity: Float
    )

    external fun nativeApplyProgressiveBokeh(
        bitmap: Bitmap,
        depthMap: FloatArray,
        depthW: Int,
        depthH: Int,
        subjMask: FloatArray,
        maskW: Int,
        maskH: Int,
        focalDepth: Float,
        blurStrength: Float,
        ambientLightFactor: Float
    )

    external fun nativeAlignAndFuseFrames(
        bitmaps: Array<Bitmap>,
        output: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    )

    external fun nativeChromaDenoiseNoTint(bitmap: Bitmap, strength: Float)

    external fun nativeApplyHighlightRecoveryTone(
        bitmap: Bitmap,
        hdrStrength: Float,
        contrast: Float,
        saturation: Float,
        clarity: Float
    )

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

    fun yuv420ToRgbaSafe(
        yBuffer: ByteBuffer,
        uBuffer: ByteBuffer,
        vBuffer: ByteBuffer,
        yStride: Int,
        uStride: Int,
        vStride: Int,
        uPixelStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        outBitmap: Bitmap
    ): Boolean {
        if (!isLoaded || !yBuffer.isDirect || !uBuffer.isDirect || !vBuffer.isDirect) return false
        return try {
            nativeYuv420ToRgba(
                yBuffer, uBuffer, vBuffer,
                yBuffer.position(), uBuffer.position(), vBuffer.position(),
                yStride, uStride, vStride, uPixelStride, vPixelStride,
                width, height, outBitmap
            )
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeYuv420ToRgba failed", e)
            false
        }
    }

    fun temporalSpatialDenoiseSafe(
        frames: Array<Bitmap>,
        output: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    ): Boolean {
        if (!isLoaded || frames.isEmpty()) return false
        return try {
            nativeTemporalSpatialDenoise(frames, output, lumaStrength, chromaStrength)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeTemporalSpatialDenoise failed", e)
            false
        }
    }

    fun denoiseYCbCrSafe(
        bitmap: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeDenoiseYCbCr(bitmap, lumaStrength, chromaStrength)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeDenoiseYCbCr failed", e)
            false
        }
    }

    fun applyHyperOsToneAndColorSafe(
        bitmap: Bitmap,
        hdrStrength: Float,
        contrast: Float,
        saturation: Float,
        clarity: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplyHyperOsToneAndColor(bitmap, hdrStrength, contrast, saturation, clarity)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplyHyperOsToneAndColor failed", e)
            false
        }
    }

    external fun nativeApplySkinToneAwareColor(
        bitmap: Bitmap,
        saturation: Float,
        contrast: Float
    )

    fun applyProgressiveBokehSafe(
        bitmap: Bitmap,
        depthMap: FloatArray,
        depthW: Int,
        depthH: Int,
        subjMask: FloatArray,
        maskW: Int,
        maskH: Int,
        focalDepth: Float,
        blurStrength: Float,
        ambientLightFactor: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplyProgressiveBokeh(
                bitmap, depthMap, depthW, depthH, subjMask, maskW, maskH,
                focalDepth, blurStrength, ambientLightFactor
            )
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplyProgressiveBokeh failed", e)
            false
        }
    }

    fun alignAndFuseFramesSafe(
        frames: Array<Bitmap>,
        output: Bitmap,
        lumaStrength: Float,
        chromaStrength: Float
    ): Boolean {
        if (!isLoaded || frames.isEmpty()) return false
        return try {
            nativeAlignAndFuseFrames(frames, output, lumaStrength, chromaStrength)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeAlignAndFuseFrames failed", e)
            false
        }
    }

    fun chromaDenoiseNoTintSafe(
        bitmap: Bitmap,
        strength: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeChromaDenoiseNoTint(bitmap, strength)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeChromaDenoiseNoTint failed", e)
            false
        }
    }

    fun applyHighlightRecoveryToneSafe(
        bitmap: Bitmap,
        hdrStrength: Float,
        contrast: Float,
        saturation: Float,
        clarity: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplyHighlightRecoveryTone(bitmap, hdrStrength, contrast, saturation, clarity)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplyHighlightRecoveryTone failed", e)
            false
        }
    }

    fun applySkinToneAwareColorSafe(
        bitmap: Bitmap,
        saturation: Float,
        contrast: Float
    ): Boolean {
        if (!isLoaded) return false
        return try {
            nativeApplySkinToneAwareColor(bitmap, saturation, contrast)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "nativeApplySkinToneAwareColor failed", e)
            false
        }
    }
}
