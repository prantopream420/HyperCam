package com.hypercam.camera

import android.graphics.Rect
import android.hardware.camera2.CameraMetadata
import android.util.Range
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Scene luminance classification derived from live AE metadata (ISO + exposure time).
 */
enum class SceneLuminance {
    BRIGHT_OUTDOOR,
    HARSH_MIXED,
    INDOOR_NORMAL,
    LOW_LIGHT
}

/**
 * Per-lens post-processing tuning applied in [com.hypercam.processing.ImageProcessor].
 */
data class PostProcessProfile(
    val lumaNrScale: Float,
    val chromaNrScale: Float,
    val hdrStrengthScale: Float,
    val contrastOffset: Float,
    val clarityBoost: Float,
    val sharpenStrength: Float
)

/**
 * Per-lens (front vs. back) calibration, scene-luminance classification,
 * hand-shake shutter capping, and HDR bracket scheduling.
 */
object LensCalibration {

    const val MAX_HANDHELD_SHUTTER_PHOTO_NS = 33_333_333L // 1/30s
    const val MAX_HANDHELD_SHUTTER_NIGHT_NS = 66_666_666L // 1/15s
    const val MAX_HANDHELD_SHUTTER_FRONT_NS = 33_333_333L // 1/30s

    /**
     * Classify scene luminance from sensor ISO and shutter time.
     */
    fun classifyScene(iso: Int?, exposureNs: Long?): SceneLuminance {
        if (iso == null || exposureNs == null || exposureNs <= 0L) {
            return SceneLuminance.INDOOR_NORMAL
        }
        // Approximate EV100-like index: lower (iso * exposure) => brighter scene
        val isoSeconds = (iso.toDouble() / 100.0) * (exposureNs.toDouble() / 1_000_000_000.0)
        return when {
            isoSeconds <= 0.0035 -> SceneLuminance.BRIGHT_OUTDOOR   // e.g. <= 1/300s @ ISO 100
            isoSeconds <= 0.015  -> SceneLuminance.HARSH_MIXED      // e.g. 1/300s..1/65s @ ISO 100
            isoSeconds <= 0.090  -> SceneLuminance.INDOOR_NORMAL    // e.g. indoor / shade
            else                 -> SceneLuminance.LOW_LIGHT        // dim indoor / night
        }
    }

    /**
     * Default AE EV compensation (in EV stops, not HAL steps) when user hasn't dialed manual EV.
     * Prevents highlight blowout in bright outdoor daylight and on front-facing sensors.
     */
    fun defaultEvBiasStops(
        isFrontCamera: Boolean,
        scene: SceneLuminance,
        hdrEnabled: Boolean
    ): Float {
        if (isFrontCamera) {
            return when (scene) {
                SceneLuminance.BRIGHT_OUTDOOR -> -0.50f
                SceneLuminance.HARSH_MIXED -> -0.35f
                else -> -0.25f
            }
        }
        return when (scene) {
            SceneLuminance.BRIGHT_OUTDOOR -> if (hdrEnabled) -0.35f else -0.25f
            SceneLuminance.HARSH_MIXED -> if (hdrEnabled) -0.20f else 0.0f
            else -> 0.0f
        }
    }

    /**
     * Compute EV stop offsets for each frame in an HDR burst, tailored to scene luminance and lens.
     * Frame 0 is always the base exposure (0.0 EV) so it serves as a clean anchor.
     */
    fun computeHdrBracketEvOffsets(
        scene: SceneLuminance,
        burstCount: Int,
        isFrontCamera: Boolean
    ): FloatArray {
        val n = burstCount.coerceAtLeast(1)
        val template: FloatArray = if (isFrontCamera) {
            when (scene) {
                SceneLuminance.BRIGHT_OUTDOOR -> floatArrayOf(0.0f, -1.25f, -0.65f, 0.35f, 0.0f)
                SceneLuminance.HARSH_MIXED -> floatArrayOf(0.0f, -1.35f, 0.65f, -0.65f, 0.0f)
                SceneLuminance.INDOOR_NORMAL -> floatArrayOf(0.0f, -0.85f, 0.60f, 0.0f, 0.0f)
                SceneLuminance.LOW_LIGHT -> floatArrayOf(0.0f, 0.0f, -0.60f, 0.55f, 0.0f)
            }
        } else {
            when (scene) {
                SceneLuminance.BRIGHT_OUTDOOR -> floatArrayOf(0.0f, -1.35f, -2.15f, 0.35f, -0.75f)
                SceneLuminance.HARSH_MIXED -> floatArrayOf(0.0f, -1.65f, 1.05f, -0.80f, 0.0f)
                SceneLuminance.INDOOR_NORMAL -> floatArrayOf(0.0f, -1.10f, 0.85f, 0.0f, 0.0f)
                SceneLuminance.LOW_LIGHT -> floatArrayOf(0.0f, 0.0f, -0.75f, 0.70f, 0.0f)
            }
        }
        return FloatArray(n) { idx -> template[idx.coerceAtMost(template.lastIndex)] }
    }

    /**
     * Trade off long shutter speed for higher ISO when hand-held shutter would cause motion blur,
     * keeping total exposure (ISO * shutter) equivalent within sensor limits.
     */
    fun capHandheldExposure(
        iso: Int,
        exposureNs: Long,
        maxHandheldNs: Long,
        isoRange: Range<Int>,
        exposureRange: Range<Long>
    ): Pair<Int, Long> = capHandheldExposure(
        iso = iso,
        exposureNs = exposureNs,
        maxHandheldNs = maxHandheldNs,
        minIso = isoRange.lower,
        maxIso = isoRange.upper,
        minExpNs = exposureRange.lower,
        maxExpNs = exposureRange.upper
    )

    fun capHandheldExposure(
        iso: Int,
        exposureNs: Long,
        maxHandheldNs: Long,
        minIso: Int,
        maxIso: Int,
        minExpNs: Long,
        maxExpNs: Long
    ): Pair<Int, Long> {
        val clampedExp = exposureNs.coerceIn(minExpNs, maxExpNs)
        val clampedIso = iso.coerceIn(minIso, maxIso)
        if (clampedExp <= maxHandheldNs) {
            return clampedIso to clampedExp
        }
        val targetExp = maxHandheldNs.coerceIn(minExpNs, maxExpNs)
        val ratio = clampedExp.toDouble() / targetExp.toDouble()
        val boostedIso = (clampedIso * ratio).roundToInt().coerceIn(minIso, maxIso)
        // If ISO hit ceiling, allow shutter to extend only as much as needed to maintain exposure
        val actualBoost = boostedIso.toDouble() / clampedIso.toDouble().coerceAtLeast(1.0)
        val finalExp = if (actualBoost < ratio * 0.98) {
            (clampedExp / actualBoost).toLong().coerceIn(minExpNs, maxExpNs)
        } else {
            targetExp
        }
        return boostedIso to finalExp
    }

    /**
     * Convert an EV stop offset to a target shutter speed (ns) and ISO, clamping to handheld limits.
     */
    fun computeBracketExposure(
        baseIso: Int,
        baseExpNs: Long,
        evStopOffset: Float,
        maxHandheldNs: Long,
        isoRange: Range<Int>,
        exposureRange: Range<Long>
    ): Pair<Int, Long> {
        val multiplier = 2.0.pow(evStopOffset.toDouble())
        val rawExp = (baseExpNs.toDouble() * multiplier).toLong()
        return capHandheldExposure(
            iso = baseIso,
            exposureNs = rawExp,
            maxHandheldNs = maxHandheldNs,
            isoRange = isoRange,
            exposureRange = exposureRange
        )
    }

    /**
     * Normalized display-space metering box `[left, top, right, bottom]` in `[0f, 1f]`
     * for default (non-tapped) AE metering.
     * - Front camera: upper-center selfie framing.
     * - Back camera: center-weighted region avoiding top-edge sky dominance.
     */
    fun defaultMeteringNormalizedBox(isFrontCamera: Boolean): FloatArray {
        return if (isFrontCamera) {
            floatArrayOf(0.22f, 0.16f, 0.78f, 0.68f)
        } else {
            floatArrayOf(0.18f, 0.24f, 0.82f, 0.80f)
        }
    }

    /**
     * Transform a normalized display-space box `[l, t, r, b]` into sensor active-array coordinates.
     */
    fun mapNormalizedBoxToSensorRect(
        box: FloatArray,
        sensorRect: Rect,
        sensorOrientation: Int,
        isFrontCamera: Boolean
    ): Rect {
        val corners = listOf(
            box[0] to box[1],
            box[2] to box[3]
        ).map { (vx, vy) ->
            val nx = if (isFrontCamera) 1f - vx else vx
            val ny = vy
            val (sx, sy) = when (sensorOrientation) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }
            (sx.coerceIn(0f, 1f) * sensorRect.width()).roundToInt() to
                (sy.coerceIn(0f, 1f) * sensorRect.height()).roundToInt()
        }
        val left = min(corners[0].first, corners[1].first).coerceIn(0, max(0, sensorRect.width() - 1))
        val right = max(corners[0].first, corners[1].first).coerceIn(left + 1, sensorRect.width())
        val top = min(corners[0].second, corners[1].second).coerceIn(0, max(0, sensorRect.height() - 1))
        val bottom = max(corners[0].second, corners[1].second).coerceIn(top + 1, sensorRect.height())
        return Rect(left, top, right, bottom)
    }

    /**
     * Choose the best supported Camera2 NOISE_REDUCTION_MODE for the current capture path.
     * Multi-frame YUV bursts prefer MINIMAL/FAST so HAL doesn't smear detail before C++ alignment.
     */
    fun selectNoiseReductionMode(
        availableModes: Set<Int>,
        isStillCapture: Boolean,
        isMultiFrameYuv: Boolean,
        isFrontCamera: Boolean
    ): Int {
        if (!isStillCapture) {
            return if (availableModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST)) {
                CameraMetadata.NOISE_REDUCTION_MODE_FAST
            } else CameraMetadata.NOISE_REDUCTION_MODE_OFF
        }
        if (isMultiFrameYuv) {
            return when {
                availableModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL) ->
                    CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                availableModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST) ->
                    CameraMetadata.NOISE_REDUCTION_MODE_FAST
                else -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
            }
        }
        if (isFrontCamera) {
            return if (availableModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST)) {
                CameraMetadata.NOISE_REDUCTION_MODE_FAST
            } else CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        }
        return if (availableModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)) {
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        } else CameraMetadata.NOISE_REDUCTION_MODE_FAST
    }

    /**
     * Choose the best supported Camera2 EDGE_MODE for the current capture path.
     */
    fun selectEdgeMode(
        availableModes: Set<Int>,
        isStillCapture: Boolean,
        isMultiFrameYuv: Boolean,
        isFrontCamera: Boolean
    ): Int {
        if (!isStillCapture) {
            return if (availableModes.contains(CameraMetadata.EDGE_MODE_FAST)) {
                CameraMetadata.EDGE_MODE_FAST
            } else CameraMetadata.EDGE_MODE_OFF
        }
        if (isMultiFrameYuv) {
            return if (availableModes.contains(CameraMetadata.EDGE_MODE_FAST)) {
                CameraMetadata.EDGE_MODE_FAST
            } else CameraMetadata.EDGE_MODE_OFF
        }
        if (isFrontCamera && availableModes.contains(CameraMetadata.EDGE_MODE_HIGH_QUALITY)) {
            return CameraMetadata.EDGE_MODE_HIGH_QUALITY
        }
        return if (availableModes.contains(CameraMetadata.EDGE_MODE_FAST)) {
            CameraMetadata.EDGE_MODE_FAST
        } else CameraMetadata.EDGE_MODE_OFF
    }

    /**
     * Return per-lens post-processing multipliers for [com.hypercam.processing.ImageProcessor].
     */
    fun postProcessProfile(isFrontCamera: Boolean): PostProcessProfile {
        return if (isFrontCamera) {
            PostProcessProfile(
                lumaNrScale = 0.58f,
                chromaNrScale = 1.05f,
                hdrStrengthScale = 0.62f,
                contrastOffset = 0.04f,
                clarityBoost = 0.08f,
                sharpenStrength = 0.24f
            )
        } else {
            PostProcessProfile(
                lumaNrScale = 1.0f,
                chromaNrScale = 1.0f,
                hdrStrengthScale = 1.0f,
                contrastOffset = 0.0f,
                clarityBoost = 0.0f,
                sharpenStrength = 0.14f
            )
        }
    }
}
