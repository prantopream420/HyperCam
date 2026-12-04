package com.hypercam.camera

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LensCalibrationTest {

    @Test
    fun classifySceneDetectsBrightOutdoorAndLowLight() {
        assertEquals(SceneLuminance.BRIGHT_OUTDOOR, LensCalibration.classifyScene(iso = 50, exposureNs = 1_000_000L))
        assertEquals(SceneLuminance.HARSH_MIXED, LensCalibration.classifyScene(iso = 100, exposureNs = 8_000_000L))
        assertEquals(SceneLuminance.INDOOR_NORMAL, LensCalibration.classifyScene(iso = 400, exposureNs = 16_000_000L))
        assertEquals(SceneLuminance.LOW_LIGHT, LensCalibration.classifyScene(iso = 1600, exposureNs = 50_000_000L))
    }

    @Test
    fun frontAndBackHaveDistinctEvBiasesAndPostProfiles() {
        val frontBias = LensCalibration.defaultEvBiasStops(
            isFrontCamera = true,
            scene = SceneLuminance.BRIGHT_OUTDOOR,
            hdrEnabled = true
        )
        val backBias = LensCalibration.defaultEvBiasStops(
            isFrontCamera = false,
            scene = SceneLuminance.INDOOR_NORMAL,
            hdrEnabled = false
        )
        assertTrue("Front outdoor bias should be negative to protect highlights", frontBias < 0f)
        assertEquals(0f, backBias, 1e-4f)

        val frontProfile = LensCalibration.postProcessProfile(isFrontCamera = true)
        val backProfile = LensCalibration.postProcessProfile(isFrontCamera = false)
        assertTrue("Front camera should use gentler luma NR to keep facial clarity", frontProfile.lumaNrScale < backProfile.lumaNrScale)
        assertTrue("Front camera should have higher contrast offset", frontProfile.contrastOffset > backProfile.contrastOffset)
        assertTrue("Front camera should have gentler HDR lift", frontProfile.hdrStrengthScale < backProfile.hdrStrengthScale)
    }

    @Test
    fun brightOutdoorHdrBracketsPrioritizeHighlightProtection() {
        val offsets = LensCalibration.computeHdrBracketEvOffsets(
            scene = SceneLuminance.BRIGHT_OUTDOOR,
            burstCount = 4,
            isFrontCamera = false
        )
        assertEquals(4, offsets.size)
        assertEquals(0f, offsets[0], 1e-4f)
        assertTrue("Bright outdoor should include strong negative bracket", offsets.min() <= -2.0f)
    }

    @Test
    fun handheldExposureCapTradesShutterForIso() {
        val (iso, exp) = LensCalibration.capHandheldExposure(
            iso = 100,
            exposureNs = 100_000_000L, // 100ms
            maxHandheldNs = 33_333_333L, // 1/30s
            minIso = 50,
            maxIso = 3200,
            minExpNs = 10_000L,
            maxExpNs = 1_000_000_000L
        )
        assertEquals(33_333_333L, exp)
        assertTrue("ISO should scale up (~300) when shutter is capped 3x", iso in 295..305)
    }

    @Test
    fun multiFrameYuvSelectsMinimalNoiseReduction() {
        val modes = setOf(
            CameraMetadata.NOISE_REDUCTION_MODE_OFF,
            CameraMetadata.NOISE_REDUCTION_MODE_FAST,
            CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL,
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        )
        val selected = LensCalibration.selectNoiseReductionMode(
            availableModes = modes,
            isStillCapture = true,
            isMultiFrameYuv = true,
            isFrontCamera = false
        )
        assertEquals(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL, selected)

        val frontSingle = LensCalibration.selectNoiseReductionMode(
            availableModes = modes,
            isStillCapture = true,
            isMultiFrameYuv = false,
            isFrontCamera = true
        )
        assertEquals(CameraMetadata.NOISE_REDUCTION_MODE_FAST, frontSingle)
        assertFalse(frontSingle == CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
    }
}
