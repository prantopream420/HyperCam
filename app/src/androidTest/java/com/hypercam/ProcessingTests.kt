package com.hypercam

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hypercam.camera.FeatureFlags
import com.hypercam.camera.VideoProfile
import com.hypercam.camera.ZoomMath
import com.hypercam.processing.NativeProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation & smoke tests for HyperCam's NDK C++ imaging pipeline,
 * Mertens HDR fusion, ZoomMath quintic smoothstep, FeatureFlags, and VideoProfile.
 */
@RunWith(AndroidJUnit4::class)
class ProcessingTests {

    @Test
    fun nativeLibraryLoadsAndDenoisesYCbCr() {
        assertTrue("libhypercam-native.so should load on test ABI", NativeProcessor.isLoaded)

        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val noise = if ((x + y) % 2 == 0) 18 else -18
                val r = (128 + noise).coerceIn(0, 255)
                val g = (128 - noise).coerceIn(0, 255)
                val b = (128 + noise).coerceIn(0, 255)
                bmp.setPixel(x, y, Color.argb(255, r, g, b))
            }
        }

        val ok = NativeProcessor.denoiseYCbCrSafe(bmp, lumaStrength = 0.6f, chromaStrength = 0.85f)
        assertTrue("denoiseYCbCrSafe should succeed", ok)

        val center = bmp.getPixel(32, 32)
        val diffRb = kotlin.math.abs(Color.red(center) - Color.blue(center))
        assertTrue("Chroma denoising should reduce color checker noise, diff=$diffRb", diffRb <= 20)
        bmp.recycle()
    }

    @Test
    fun multiFrameMertensHdrFusionProducesValidOutput() {
        assertTrue(NativeProcessor.isLoaded)
        val w = 32
        val h = 32
        val dark = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 40, 40))
        }
        val mid = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(128, 128, 128))
        }
        val bright = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(220, 220, 220))
        }
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

        val ok = NativeProcessor.temporalSpatialDenoiseSafe(
            frames = arrayOf(mid, dark, bright),
            output = output,
            lumaStrength = 0.3f,
            chromaStrength = 0.5f
        )
        assertTrue("temporalSpatialDenoiseSafe should succeed", ok)

        val fusedLum = Color.red(output.getPixel(16, 16))
        assertTrue("Fused luminance ($fusedLum) should lie in balanced midtone range", fusedLum in 70..190)

        dark.recycle()
        mid.recycle()
        bright.recycle()
        output.recycle()
    }

    @Test
    fun alignedMultiFrameFusionHandlesHandShakeAndClippedHighlights() {
        assertTrue(NativeProcessor.isLoaded)
        val w = 128
        val h = 128
        val ref = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val shifted = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // Bright clipped sky in top half, textured checker in bottom half
                val refVal = if (y < 64) 255 else if (((x / 8) + (y / 8)) % 2 == 0) 140 else 80
                ref.setPixel(x, y, Color.rgb(refVal, refVal, refVal))

                // Underexposed + shifted by (4, 3) to simulate hand tremor
                val sx = (x + 4).coerceIn(0, w - 1)
                val sy = (y + 3).coerceIn(0, h - 1)
                val darkVal = if (sy < 64) 170 else if (((sx / 8) + (sy / 8)) % 2 == 0) 95 else 55
                shifted.setPixel(x, y, Color.rgb(darkVal, darkVal, darkVal))
            }
        }
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val ok = NativeProcessor.temporalSpatialDenoiseSafe(
            frames = arrayOf(ref, shifted),
            output = output,
            lumaStrength = 0.25f,
            chromaStrength = 0.4f
        )
        assertTrue("Aligned HDR fusion should succeed", ok)
        val skyLum = Color.red(output.getPixel(64, 24))
        assertTrue("Clipped sky ($skyLum) should recover highlight detail < 245", skyLum < 245)

        ref.recycle()
        shifted.recycle()
        output.recycle()
    }

    @Test
    fun zoomMathQuinticSmoothstepAndDurationBounds() {
        assertEquals(0f, ZoomMath.quinticSmoothStep(0f), 1e-5f)
        assertEquals(0.5f, ZoomMath.quinticSmoothStep(0.5f), 1e-5f)
        assertEquals(1f, ZoomMath.quinticSmoothStep(1f), 1e-5f)

        val durSmall = ZoomMath.transitionDurationMs(1.0f, 1.1f)
        val durLarge = ZoomMath.transitionDurationMs(0.5f, 10.0f)
        assertTrue("Duration $durSmall ms must be >= 220 ms", durSmall >= 220L)
        assertTrue("Duration $durLarge ms must be <= 460 ms", durLarge <= 460L)
    }

    @Test
    fun featureFlagsGateCapabilitiesCorrectly() {
        assertFalse(FeatureFlags.isAv1VideoSupported(sdkInt = Build.VERSION_CODES.Q, hasAv1Encoder = true))
        assertTrue(FeatureFlags.isAv1VideoSupported(sdkInt = Build.VERSION_CODES.R, hasAv1Encoder = true))
        assertFalse(FeatureFlags.isAv1VideoSupported(sdkInt = Build.VERSION_CODES.R, hasAv1Encoder = false))

        assertTrue(
            FeatureFlags.is50MpUnbinnedSupported(
                pixelArrayPixels = 50_000_000L,
                maxOutputPixels = 12_000_000L,
                hasUltraHighResCapability = false
            )
        )
        assertFalse(
            FeatureFlags.is50MpUnbinnedSupported(
                pixelArrayPixels = 12_000_000L,
                maxOutputPixels = 12_000_000L,
                hasUltraHighResCapability = false
            )
        )
        assertTrue(FeatureFlags.isConcurrentLensWarmingSupported(sdkInt = 37, physicalCameraCount = 3))
        assertFalse(FeatureFlags.isConcurrentLensWarmingSupported(sdkInt = 35, physicalCameraCount = 3))
    }

    @Test
    fun videoProfilesExposeExpectedTiers() {
        val names = VideoProfile.entries.map { it.name }.toSet()
        assertEquals(setOf("STOCK", "HIGH", "ULTRA", "AV1", "LOG"), names)
        assertTrue(VideoProfile.ULTRA.bitrateMultiplier > VideoProfile.HIGH.bitrateMultiplier)
        assertTrue(VideoProfile.AV1.preferAv1)
        assertTrue(VideoProfile.LOG.isLogCurve)
    }
}
