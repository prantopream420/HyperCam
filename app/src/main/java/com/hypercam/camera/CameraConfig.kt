@file:Suppress("unused")

package com.hypercam.camera

import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────────
// Camera mode
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Top-level shooting mode.  Each mode may alter the capture pipeline
 * (e.g. multi-frame HDR for NIGHT, depth map for PORTRAIT).
 */
enum class CameraMode {
    /** Standard still-image capture. */
    PHOTO,

    /** Video recording. */
    VIDEO,

    /** Shallow depth-of-field with software bokeh. */
    PORTRAIT,

    /** Multi-frame low-light capture. */
    NIGHT,

    /** Full manual control over ISO, shutter speed, focus, WB. */
    PRO,

    /** High-resolution 50 MP capture (uses full sensor readout). */
    HIGHRES_50MP,

    /** Panorama (stitched from multiple frames). */
    PANO
}

// ─────────────────────────────────────────────────────────────────────────────
// Flash mode
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Flash behaviour during capture.
 *
 * @property camera2AeMode  The AE mode that the Camera2 pipeline should use.
 * @property camera2FlashMode  The flash mode that the Camera2 pipeline should use.
 */
enum class FlashMode(
    val camera2AeMode: Int,
    val camera2FlashMode: Int
) {
    /** Flash is never fired. */
    OFF(
        camera2AeMode = CameraMetadata.CONTROL_AE_MODE_ON,
        camera2FlashMode = CameraMetadata.FLASH_MODE_OFF
    ),

    /** Flash is always fired. */
    ON(
        camera2AeMode = CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH,
        camera2FlashMode = CameraMetadata.FLASH_MODE_SINGLE
    ),

    /** Flash is fired automatically when the scene is dark. */
    AUTO(
        camera2AeMode = CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH,
        camera2FlashMode = CameraMetadata.FLASH_MODE_OFF
    ),

    /** Flash stays on continuously (torch). Useful for video. */
    TORCH(
        camera2AeMode = CameraMetadata.CONTROL_AE_MODE_ON,
        camera2FlashMode = CameraMetadata.FLASH_MODE_TORCH
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// White-balance preset
// ─────────────────────────────────────────────────────────────────────────────

/**
 * White-balance presets that map to Camera2's AWB modes.
 *
 * @property camera2AwbMode  Corresponding [CameraMetadata] AWB constant.
 * @property labelKelvin  Approximate colour temperature for display purposes.
 */
enum class WhiteBalancePreset(
    val camera2AwbMode: Int,
    val labelKelvin: Int
) {
    AUTO(CameraMetadata.CONTROL_AWB_MODE_AUTO, 0),
    DAYLIGHT(CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT, 5500),
    CLOUDY(CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, 6500),
    TUNGSTEN(CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT, 2700),
    FLUORESCENT(CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT, 4000),
    SHADE(CameraMetadata.CONTROL_AWB_MODE_SHADE, 7500)
}

// ─────────────────────────────────────────────────────────────────────────────
// Aspect ratio
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Supported viewfinder / capture aspect ratios.
 *
 * @property widthRatio  Width component of the ratio.
 * @property heightRatio  Height component of the ratio.
 */
enum class AspectRatio(
    val widthRatio: Int,
    val heightRatio: Int
) {
    /** 4∶3 — maximum field of view on most sensors. */
    RATIO_4_3(4, 3),

    /** 16∶9 — widescreen. */
    RATIO_16_9(16, 9),

    /** 1∶1 — square. */
    RATIO_1_1(1, 1),

    /** Full sensor — uses the native sensor aspect ratio. */
    RATIO_FULL(0, 0);

    /** Floating-point aspect ratio, or [Float.NaN] for [RATIO_FULL]. */
    val value: Float
        get() = if (this == RATIO_FULL) Float.NaN
                else widthRatio.toFloat() / heightRatio.toFloat()
}

// ─────────────────────────────────────────────────────────────────────────────
// Video quality
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Target recording resolution.
 *
 * @property width   Horizontal pixel count.
 * @property height  Vertical pixel count.
 * @property label   Human-readable label for the UI.
 */
enum class VideoQuality(
    val width: Int,
    val height: Int,
    val fps: Int,
    val label: String
) {
    HD_720(1280, 720, 30, "720p"),
    FHD_1080_30(1920, 1080, 30, "1080p 30"),
    FHD_1080_60(1920, 1080, 60, "1080p 60"),
    UHD_4K_30(3840, 2160, 30, "4K 30"),
    UHD_4K_60(3840, 2160, 60, "4K 60");

    /** Convenience [Size] for passing to the capture pipeline. */
    val size: Size get() = Size(width, height)
}

// ─────────────────────────────────────────────────────────────────────────────
// Timer delay
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Self-timer countdown before capture.
 *
 * @property seconds  Delay in seconds (0 = immediate).
 */
enum class TimerDelay(val seconds: Int) {
    OFF(0),
    SEC_3(3),
    SEC_5(5),
    SEC_10(10)
}

// ─────────────────────────────────────────────────────────────────────────────
// Grid overlay
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Composition guide overlaid on the viewfinder.
 */
enum class GridType {
    /** No overlay. */
    NONE,

    /** Classic 3 × 3 grid. */
    RULE_OF_THIRDS,

    /** Fibonacci / golden-ratio spiral grid. */
    GOLDEN_RATIO,

    /** Simple centre crosshair. */
    CROSSHAIR
}

// ─────────────────────────────────────────────────────────────────────────────
// Camera info (read-only device capabilities)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Immutable snapshot of the capabilities reported by a physical camera.
 *
 * Populated once during camera enumeration from [CameraCharacteristics].
 *
 * @property cameraId            Camera2 camera ID string.
 * @property lensFacing          One of [CameraCharacteristics.LENS_FACING_FRONT],
 *                               [CameraCharacteristics.LENS_FACING_BACK], or
 *                               [CameraCharacteristics.LENS_FACING_EXTERNAL].
 * @property sensorSize          Physical size of the sensor.
 * @property focalLengths        Available focal lengths (mm).
 * @property apertures           Available aperture values (f-number).
 * @property isoRange            Supported ISO sensitivity range.
 * @property exposureRange       Supported exposure-time range (nanoseconds).
 * @property maxZoom             Maximum digital zoom ratio.
 * @property hasFlash            Whether the camera has a flash unit.
 * @property hardwareLevel       Camera2 hardware support level
 *                               (LEGACY / LIMITED / FULL / LEVEL_3).
 * @property capabilities        Set of supported
 *                               [CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES] values.
 * @property supportedSizes      Available still-capture output sizes.
 * @property supportedVideoSizes Available video-recording output sizes.
 */
data class CameraInfo(
    val cameraId: String,
    val lensFacing: Int = CameraCharacteristics.LENS_FACING_BACK,
    val sensorSize: SizeF = SizeF(0f, 0f),
    val focalLengths: FloatArray = floatArrayOf(),
    val apertures: FloatArray = floatArrayOf(),
    val isoRange: Range<Int> = Range(100, 3200),
    val exposureRange: Range<Long> = Range(10_000L, 1_000_000_000L),
    val aeCompensationRange: Range<Int> = Range(-12, 12),
    val aeCompensationStep: Float = 1f / 3f,
    val minFocusDistance: Float = 10f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val hasFlash: Boolean = false,
    val hasOpticalStabilization: Boolean = false,
    val hasVideoStabilization: Boolean = false,
    val supportsHdrScene: Boolean = false,
    val hardwareLevel: Int = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY,
    val capabilities: Set<Int> = emptySet(),
    val availableAeModes: Set<Int> = emptySet(),
    val availableAfModes: Set<Int> = emptySet(),
    val availableEdgeModes: Set<Int> = emptySet(),
    val availableNoiseReductionModes: Set<Int> = emptySet(),
    val availableTonemapModes: Set<Int> = emptySet(),
    val activeArraySize: Rect? = null,
    val maxAfRegions: Int = 0,
    val maxAeRegions: Int = 0,
    val supportedSizes: List<Size> = emptyList(),
    val supportedPreviewSizes: List<Size> = emptyList(),
    val supportedVideoSizes: List<Size> = emptyList()
) {
    /** `true` when the camera supports full manual control. */
    val isManualSupported: Boolean
        get() = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
        )

    /** `true` when RAW capture is available. */
    val isRawSupported: Boolean
        get() = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
        )

    /** `true` when the camera is the rear (back) lens. */
    val isBackCamera: Boolean
        get() = lensFacing == CameraCharacteristics.LENS_FACING_BACK

    /** `true` when the camera is the front (selfie) lens. */
    val isFrontCamera: Boolean
        get() = lensFacing == CameraCharacteristics.LENS_FACING_FRONT

    /** `true` when the lens has fixed focus (e.g. many front cameras). */
    val isFixedFocus: Boolean
        get() = minFocusDistance <= 0f ||
            (availableAfModes.isNotEmpty() && availableAfModes.none { it != CameraMetadata.CONTROL_AF_MODE_OFF })

    /** Convert an EV stop delta (e.g. -1.5f) into HAL compensation steps, clamped to [aeCompensationRange]. */
    fun evToCompensationSteps(evDelta: Float): Int {
        val step = if (aeCompensationStep > 0.01f) aeCompensationStep else (1f / 3f)
        val raw = (evDelta / step).roundToInt()
        return raw.coerceIn(aeCompensationRange.lower, aeCompensationRange.upper)
    }

    // FloatArray does not participate in data-class equals/hashCode by default.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraInfo) return false
        return cameraId == other.cameraId &&
                lensFacing == other.lensFacing &&
                sensorSize == other.sensorSize &&
                focalLengths.contentEquals(other.focalLengths) &&
                apertures.contentEquals(other.apertures) &&
                isoRange == other.isoRange &&
                exposureRange == other.exposureRange &&
                maxZoom == other.maxZoom &&
                hasFlash == other.hasFlash &&
                hardwareLevel == other.hardwareLevel &&
                capabilities == other.capabilities &&
                supportedSizes == other.supportedSizes &&
                supportedVideoSizes == other.supportedVideoSizes
    }

    override fun hashCode(): Int {
        var result = cameraId.hashCode()
        result = 31 * result + lensFacing
        result = 31 * result + sensorSize.hashCode()
        result = 31 * result + focalLengths.contentHashCode()
        result = 31 * result + apertures.contentHashCode()
        result = 31 * result + isoRange.hashCode()
        result = 31 * result + exposureRange.hashCode()
        result = 31 * result + maxZoom.hashCode()
        result = 31 * result + hasFlash.hashCode()
        result = 31 * result + hardwareLevel
        result = 31 * result + capabilities.hashCode()
        result = 31 * result + supportedSizes.hashCode()
        result = 31 * result + supportedVideoSizes.hashCode()
        return result
    }

    companion object {
        /**
         * Build a [CameraInfo] from raw [CameraCharacteristics].
         */
        fun fromCharacteristics(
            cameraId: String,
            chars: CameraCharacteristics
        ): CameraInfo {
            val configMap: StreamConfigurationMap? =
                chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

            val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            } else null

            val minZ = zoomRange?.lower ?: 1f
            val maxZ = zoomRange?.upper
                ?: chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
                ?: 1f

            val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: intArrayOf()
            val videoStabModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
            val sceneModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: intArrayOf()
            val aeModes = (chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()).toSet()
            val afModes = (chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()).toSet()
            val edgeModes = (chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()).toSet()
            val nrModes = (chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()).toSet()
            val tonemapModes = (chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()).toSet()
            val aeStepRational: Rational? = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            val aeStep = aeStepRational?.toFloat()?.takeIf { it > 0.01f } ?: (1f / 3f)

            val stdSizes = configMap?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.toList() ?: emptyList()
            val hiResSizes = configMap?.getHighResolutionOutputSizes(android.graphics.ImageFormat.JPEG)?.toList() ?: emptyList()
            val allJpegSizes = (stdSizes + hiResSizes).distinct()

            return CameraInfo(
                cameraId = cameraId,
                lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                    ?: CameraCharacteristics.LENS_FACING_BACK,
                sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    ?: SizeF(0f, 0f),
                focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    ?: floatArrayOf(),
                apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
                    ?: floatArrayOf(),
                isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                    ?: Range(100, 3200),
                exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                    ?: Range(10_000L, 1_000_000_000L),
                aeCompensationRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                    ?: Range(-12, 12),
                aeCompensationStep = aeStep,
                minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                    ?: 10f,
                minZoom = minZ,
                maxZoom = maxZ,
                hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                hasOpticalStabilization = oisModes.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON),
                hasVideoStabilization = videoStabModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON),
                supportsHdrScene = sceneModes.contains(CameraMetadata.CONTROL_SCENE_MODE_HDR),
                hardwareLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                    ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY,
                capabilities = (chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?: intArrayOf()).toSet(),
                availableAeModes = aeModes,
                availableAfModes = afModes,
                availableEdgeModes = edgeModes,
                availableNoiseReductionModes = nrModes,
                availableTonemapModes = tonemapModes,
                activeArraySize = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE),
                maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
                maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
                supportedSizes = allJpegSizes,
                supportedPreviewSizes = configMap
                    ?.getOutputSizes(SurfaceTexture::class.java)
                    ?.toList()
                    ?: emptyList(),
                supportedVideoSizes = configMap
                    ?.getOutputSizes(android.media.MediaRecorder::class.java)
                    ?.toList()
                    ?: emptyList()
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Capture configuration (mutable per-frame settings)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Per-frame capture parameters applied to a [android.hardware.camera2.CaptureRequest].
 *
 * All values are nullable; `null` means "let the HAL / auto-algorithm decide".
 *
 * @property iso           Sensor sensitivity (ISO).  `null` → AE decides.
 * @property shutterSpeed  Exposure time in **nanoseconds**.  `null` → AE decides.
 * @property ev            Exposure-compensation index (steps).
 * @property whiteBalance  White-balance preset.
 * @property focusDistance  Manual focus distance in **dioptres** (1 / metres).
 *                         `null` → AF decides.
 * @property flashMode     Flash behaviour.
 * @property aeMode        Camera2 AE mode override.  Normally derived from [flashMode].
 * @property afMode        Camera2 AF mode override.  `null` → continuous picture.
 * @property zoomRatio     Digital zoom ratio (1.0 = no zoom).
 */
data class CaptureConfig(
    val iso: Int? = null,
    val shutterSpeed: Long? = null,
    val ev: Int = 0,
    val whiteBalance: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val focusDistance: Float? = null,
    val flashMode: FlashMode = FlashMode.OFF,
    val aeMode: Int? = null,
    val afMode: Int? = null,
    val zoomRatio: Float = 1.0f,
    val hdrEnabled: Boolean = false
) {
    /**
     * Resolved AE mode: explicit override → derived from [flashMode].
     */
    val resolvedAeMode: Int
        get() = aeMode ?: flashMode.camera2AeMode

    /**
     * Resolved AF mode: explicit override → continuous picture AF.
     */
    val resolvedAfMode: Int
        get() = afMode ?: CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE

    /**
     * `true` when any manual exposure parameter is set, meaning AE should be
     * switched to OFF so the values are honoured.
     */
    val isManualExposure: Boolean
        get() = iso != null || shutterSpeed != null

    /**
     * `true` when manual focus distance is set, meaning AF should be OFF.
     */
    val isManualFocus: Boolean
        get() = focusDistance != null

    companion object {
        /** Fully automatic configuration — the camera decides everything. */
        val AUTO = CaptureConfig()

        /** Convenience builder for PRO mode with explicit ISO + shutter. */
        fun manualExposure(
            iso: Int,
            shutterSpeedNanos: Long,
            wb: WhiteBalancePreset = WhiteBalancePreset.AUTO,
            focusDistance: Float? = null,
            zoom: Float = 1.0f
        ): CaptureConfig = CaptureConfig(
            iso = iso,
            shutterSpeed = shutterSpeedNanos,
            ev = 0,
            whiteBalance = wb,
            focusDistance = focusDistance,
            flashMode = FlashMode.OFF,
            aeMode = CameraMetadata.CONTROL_AE_MODE_OFF,
            afMode = if (focusDistance != null) CameraMetadata.CONTROL_AF_MODE_OFF else null,
            zoomRatio = zoom
        )
    }
}
