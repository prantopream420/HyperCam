package com.hypercam.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Runtime capability & feature-flag gate reading [Build.VERSION.SDK_INT],
 * [CameraCharacteristics], and codec/device configuration to gate AV1, LOG video,
 * RAW folder routing, 50MP unbinned capture, and zoom/lens-warming options.
 */
object FeatureFlags {

    private const val MIN_50MP_PIXELS = 40_000_000L

    /**
     * Checks whether AV1 video encoding is supported on this device.
     * Requires Android 11 (API 30+) and an available AV1 video encoder.
     */
    fun isAv1VideoSupported(
        sdkInt: Int = Build.VERSION.SDK_INT,
        hasAv1Encoder: Boolean = hasAv1VideoEncoder()
    ): Boolean = sdkInt >= Build.VERSION_CODES.R && hasAv1Encoder

    private fun hasAv1VideoEncoder(): Boolean {
        return try {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            codecs.any { info ->
                info.isEncoder && info.supportedTypes.any { type ->
                    type.equals(MediaFormat.MIMETYPE_VIDEO_AV1, ignoreCase = true)
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks whether the camera sensor supports custom [TONEMAP_MODE_CONTRAST_CURVE]
     * required for HyperLog (LOG video) capture.
     */
    fun isLogVideoSupported(characteristics: CameraCharacteristics?): Boolean {
        if (characteristics == null) return true
        val modes = characteristics.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
            ?: return true
        return modes.contains(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
    }

    /**
     * Checks whether RAW/DNG capture is supported by the active sensor.
     */
    fun isRawCaptureSupported(characteristics: CameraCharacteristics?): Boolean {
        if (characteristics == null) return false
        val caps = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: return false
        return caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
    }

    /**
     * Scoped Storage `Pictures/Raw/` relative-path routing is available on Android 10 (API 29+).
     */
    fun isRawPicturesFolderSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.Q

    /**
     * Pure capability predicate for 50MP unbinned capture, testable without hardware CameraCharacteristics.
     */
    fun is50MpUnbinnedSupported(
        pixelArrayPixels: Long,
        maxOutputPixels: Long,
        hasUltraHighResCapability: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (sdkInt >= Build.VERSION_CODES.S && hasUltraHighResCapability) return true
        return pixelArrayPixels >= MIN_50MP_PIXELS || maxOutputPixels >= MIN_50MP_PIXELS
    }

    /**
     * Gates 50MP unbinned capture on sensor capability checks from [CameraCharacteristics].
     */
    fun is50MpUnbinnedSupported(
        characteristics: CameraCharacteristics?,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (characteristics == null) return false
        val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val pixelArrayPixels = if (pixelArray != null) {
            pixelArray.width.toLong() * pixelArray.height.toLong()
        } else 0L

        val caps = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        val hasUltraHighRes = if (sdkInt >= Build.VERSION_CODES.S && caps != null) {
            caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR)
        } else false

        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val hiResSizes = map?.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().toList() +
            map?.getOutputSizes(ImageFormat.JPEG).orEmpty().toList()
        val maxOutputPixels = hiResSizes.maxOfOrNull { it.width.toLong() * it.height.toLong() } ?: 0L

        return is50MpUnbinnedSupported(
            pixelArrayPixels = pixelArrayPixels,
            maxOutputPixels = maxOutputPixels,
            hasUltraHighResCapability = hasUltraHighRes,
            sdkInt = sdkInt
        )
    }

    /**
     * Checks whether interactive zoom controls should be shown for this camera.
     */
    fun isZoomControlSupported(characteristics: CameraCharacteristics?): Boolean {
        if (characteristics == null) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val range = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) return range.upper > range.lower
        }
        val maxDigital = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        return maxDigital > 1.05f
    }

    /**
     * Checks whether API 37+ concurrent/background multi-lens warming is supported.
     */
    fun isConcurrentLensWarmingSupported(
        sdkInt: Int = Build.VERSION.SDK_INT,
        physicalCameraCount: Int = 0
    ): Boolean = sdkInt >= 37 && physicalCameraCount > 1
}
