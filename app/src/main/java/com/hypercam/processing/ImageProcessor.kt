package com.hypercam.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.hardware.camera2.CaptureResult
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.hypercam.camera.AspectRatio
import com.hypercam.camera.CameraMode
import com.hypercam.camera.CaptureConfig
import com.hypercam.camera.LensCalibration
import com.hypercam.settings.ColorProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Orchestrates HyperOS-style computational photography pipeline:
 * YUV_420_888 / JPEG Decode & Orient → Front Mirror → Aspect Crop →
 * Multi-Frame Temporal & Spatial Luma/Chroma Denoising (NDK C++) →
 * HyperOS Color Science & Tone Mapping (NDK C++) → Leica Look →
 * Hardware-Depth + AI Portrait Bokeh → Display P3 → Watermark.
 */
class ImageProcessor(private val context: Context) {

    enum class LeicaLook(val displayName: String, val id: Int) {
        NATURAL("Natural", 0),
        VIVID("Vivid", 1),
        LEICA_CLASSIC("Leica Classic", 2),
        LEICA_MONOCHROM("BW Monochrom", 3),
        LEICA_CHROME("Leica Chrome", 4),
        LEICA_WARM("Warm Tone", 5)
    }

    private val lutProcessor = LutProcessor(context)
    private val watermarkEngine = WatermarkEngine(context)
    val portraitProcessor = PortraitProcessor()

    suspend fun processPhoto(
        imageData: ByteArray,
        mode: CameraMode = CameraMode.PHOTO,
        config: CaptureConfig = CaptureConfig.AUTO,
        leicaLook: LeicaLook = LeicaLook.NATURAL,
        hdrEnabled: Boolean = false,
        aiEnabled: Boolean = true,
        aspectRatio: AspectRatio = AspectRatio.RATIO_4_3,
        isFrontCamera: Boolean = false,
        mirrorFront: Boolean = true,
        colorProfile: ColorProfile = ColorProfile.DISPLAY_P3,
        watermarkEnabled: Boolean = true,
        watermarkStyle: WatermarkEngine.Style = WatermarkEngine.Style.LEICA,
        watermarkCustomText: String = "",
        exifSummary: Map<String, String>? = null
    ): Bitmap = processPhotoPayload(
        primaryBitmap = null,
        extraBitmaps = emptyList(),
        imageData = imageData,
        depthMap = null,
        captureResult = null,
        jpegOrientation = 0,
        mode = mode,
        config = config,
        leicaLook = leicaLook,
        hdrEnabled = hdrEnabled,
        aiEnabled = aiEnabled,
        aspectRatio = aspectRatio,
        isFrontCamera = isFrontCamera,
        mirrorFront = mirrorFront,
        colorProfile = colorProfile,
        watermarkEnabled = watermarkEnabled,
        watermarkStyle = watermarkStyle,
        exifSummary = exifSummary
    )

    suspend fun processPhotoPayload(
        primaryBitmap: Bitmap?,
        extraBitmaps: List<Bitmap>,
        imageData: ByteArray?,
        depthMap: DepthMapData?,
        captureResult: CaptureResult?,
        jpegOrientation: Int,
        mode: CameraMode = CameraMode.PHOTO,
        config: CaptureConfig = CaptureConfig.AUTO,
        leicaLook: LeicaLook = LeicaLook.NATURAL,
        hdrEnabled: Boolean = false,
        aiEnabled: Boolean = true,
        aspectRatio: AspectRatio = AspectRatio.RATIO_4_3,
        isFrontCamera: Boolean = false,
        mirrorFront: Boolean = true,
        colorProfile: ColorProfile = ColorProfile.DISPLAY_P3,
        watermarkEnabled: Boolean = true,
        watermarkStyle: WatermarkEngine.Style = WatermarkEngine.Style.LEICA,
        watermarkCustomText: String = "",
        exifSummary: Map<String, String>? = null
    ): Bitmap = withContext(Dispatchers.Default) {
        val mirror = isFrontCamera && mirrorFront
        var bitmap = if (primaryBitmap != null) {
            orientAndCropBitmap(primaryBitmap, jpegOrientation, mirror, aspectRatio)
        } else {
            val decoded = decodeToBitmap(imageData ?: ByteArray(0), mirrorHorizontally = mirror)
            cropToAspectRatio(decoded, aspectRatio)
        }

        val alignedExtras = extraBitmaps.mapNotNull { extra ->
            runCatching {
                val oriented = orientAndCropBitmap(extra, jpegOrientation, mirror, aspectRatio)
                if (oriented.width == bitmap.width && oriented.height == bitmap.height) {
                    oriented
                } else {
                    oriented.recycle()
                    null
                }
            }.getOrNull()
        }

        val iso = captureResult?.get(CaptureResult.SENSOR_SENSITIVITY) ?: config.iso ?: 200
        val expNs = captureResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: config.shutterSpeed ?: 16_000_000L
        val focusDist = captureResult?.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: config.focusDistance
        val isHighRes = bitmap.width.toLong() * bitmap.height.toLong() > 25_000_000L
        val lensProfile = LensCalibration.postProcessProfile(isFrontCamera)

        // 1. Multi-frame alignment + fusion with ghost rejection (handles burst
        //    stacks and true EV brackets). Falls back to temporal+spatial denoise
        //    when native fusion is unavailable.
        val baseLumaNr = when {
            isHighRes && alignedExtras.isEmpty() -> 0.08f
            mode == CameraMode.NIGHT -> ((iso - 50f) / 850f).coerceIn(0.32f, 0.85f)
            else -> ((iso - 50f) / 1100f).coerceIn(0.16f, 0.65f)
        }
        val baseChromaNr = when {
            isHighRes && alignedExtras.isEmpty() -> 0.22f
            mode == CameraMode.NIGHT -> ((iso - 40f) / 600f).coerceIn(0.45f, 0.96f)
            else -> ((iso - 40f) / 720f).coerceIn(0.34f, 0.90f)
        }
        val lumaNr = (baseLumaNr * lensProfile.lumaNrScale).coerceIn(0.05f, 0.90f)
        val chromaNr = (baseChromaNr * lensProfile.chromaNrScale).coerceIn(0.15f, 0.98f)

        val allFrames = (listOf(bitmap) + alignedExtras).toTypedArray()
        val denoisedOut = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val fused = NativeProcessor.alignAndFuseFramesSafe(allFrames, denoisedOut, lumaNr, chromaNr)
        if (!fused) {
            // Fallback: previous temporal-spatial path. If that also fails, keep
            // the original bitmap and recycle the scratch output.
            val fallbackOk = NativeProcessor.temporalSpatialDenoiseSafe(allFrames, denoisedOut, lumaNr, chromaNr)
            if (fallbackOk) {
                bitmap.recycle()
                alignedExtras.forEach { it.recycle() }
                bitmap = denoisedOut
            } else {
                denoisedOut.recycle()
                alignedExtras.forEach { it.recycle() }
            }
        } else {
            bitmap.recycle()
            alignedExtras.forEach { it.recycle() }
            bitmap = denoisedOut
        }

        // 2. Zero-tint chroma denoise with luma guidance + deep-shadow chroma gate.
        //    Eliminates any residual colour blotches / tint without brightening shadows.
        NativeProcessor.chromaDenoiseNoTintSafe(bitmap, chromaNr)

        // 3. Highlight-recovery aware tone curve: recovers clipped highlights from
        //    the green channel, applies a filmic shoulder, lifts midtones without
        //    lifting the noise floor in deep shadows (authenticity preserved).
        val baseHdrStrength = when {
            mode == CameraMode.NIGHT -> 0.88f
            hdrEnabled -> 0.82f
            mode == CameraMode.PORTRAIT -> 0.72f
            else -> 0.38f
        }
        val hdrStrength = (baseHdrStrength * lensProfile.hdrStrengthScale).coerceIn(0.15f, 0.95f)
        val baseContrast = when {
            mode == CameraMode.NIGHT -> 1.08f
            hdrEnabled -> 1.06f
            mode == CameraMode.PORTRAIT -> 1.05f
            else -> 1.05f
        }
        val contrast = (baseContrast + lensProfile.contrastOffset).coerceIn(0.90f, 1.25f)
        val saturation = if (aiEnabled) 1.08f else 1.04f
        val baseClarity = when {
            mode == CameraMode.PORTRAIT -> 0.14f
            alignedExtras.isNotEmpty() -> 0.26f
            else -> 0.20f
        }
        val clarity = (baseClarity + lensProfile.clarityBoost).coerceIn(0.0f, 0.45f)

        NativeProcessor.applyHighlightRecoveryToneSafe(bitmap, hdrStrength, contrast, saturation, clarity)

        // 4. South-Asian skin-tone aware saturation & contrast: keeps faces natural
        //    and even-toned while leaving the rest of the scene vivid & clean.
        NativeProcessor.applySkinToneAwareColorSafe(bitmap, saturation, contrast)

        // 5. Optional Leica Look (native C++ tone curves).
        if (leicaLook != LeicaLook.NATURAL) {
            applyLeicaColorScience(bitmap, leicaLook)
        }

        // 4. Hardware-accurate + AI-calibrated Portrait Bokeh
        if (mode == CameraMode.PORTRAIT) {
            // Ambient light factor: higher ISO/longer shutter -> stronger specular bokeh disc bloom
            val ambientFactor = (0.85f + (iso / 1600f) * 0.55f + (expNs / 50_000_000f) * 0.25f)
                .coerceIn(0.75f, 1.75f)
            val bokeh = portraitProcessor.applyPortraitBokeh(
                source = bitmap,
                depthMap = depthMap,
                ambientLightFactor = ambientFactor,
                aiEnabled = aiEnabled,
                focusDistance = focusDist,
                blurRadius = 0.90f
            )
            if (bokeh !== bitmap) {
                bitmap.recycle()
                bitmap = bokeh
            }
        }

        // 5. Display P3 Color Space
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && colorProfile == ColorProfile.DISPLAY_P3) {
            runCatching { bitmap.setColorSpace(ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) }
        }

        // 6. Leica Watermark
        if (watermarkEnabled) {
            val watermarked = watermarkEngine.applyWatermark(
                bitmap,
                WatermarkEngine.WatermarkConfig(
                    enabled = true,
                    style = watermarkStyle,
                    customText = watermarkCustomText
                ),
                exifSummary
            )
            if (watermarked !== bitmap) {
                bitmap.recycle()
                bitmap = watermarked
            }
        }

        bitmap
    }

    private fun orientAndCropBitmap(
        src: Bitmap,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean,
        aspectRatio: AspectRatio
    ): Bitmap {
        val matrix = Matrix()
        var needsTransform = false
        val rot = ((rotationDegrees % 360) + 360) % 360
        if (rot != 0) {
            matrix.postRotate(rot.toFloat())
            needsTransform = true
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f)
            needsTransform = true
        }
        val oriented = if (needsTransform) {
            val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            if (out !== src) src.recycle()
            out
        } else {
            src
        }
        val mutable = if (oriented.isMutable) oriented else {
            val copy = oriented.copy(Bitmap.Config.ARGB_8888, true)
            oriented.recycle()
            copy
        }
        return cropToAspectRatio(mutable, aspectRatio)
    }

    private fun decodeToBitmap(data: ByteArray, mirrorHorizontally: Boolean): Bitmap {
        val exifOrientation = try {
            ExifInterface(ByteArrayInputStream(data))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            ?: Bitmap.createBitmap(1080, 1440, Bitmap.Config.ARGB_8888)

        val matrix = Matrix()
        var needsTransform = mirrorHorizontally
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> { matrix.postRotate(90f); needsTransform = true }
            ExifInterface.ORIENTATION_ROTATE_180 -> { matrix.postRotate(180f); needsTransform = true }
            ExifInterface.ORIENTATION_ROTATE_270 -> { matrix.postRotate(270f); needsTransform = true }
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { matrix.preScale(-1f, 1f); needsTransform = true }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { matrix.preScale(1f, -1f); needsTransform = true }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.preScale(-1f, 1f); needsTransform = true
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.preScale(-1f, 1f); needsTransform = true
            }
        }
        if (mirrorHorizontally) {
            matrix.postScale(-1f, 1f)
        }

        if (!needsTransform) return decoded

        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return if (oriented.isMutable) oriented else {
            val copy = oriented.copy(Bitmap.Config.ARGB_8888, true)
            oriented.recycle()
            copy
        }
    }

    private fun cropToAspectRatio(bitmap: Bitmap, aspectRatio: AspectRatio): Bitmap {
        if (aspectRatio == AspectRatio.RATIO_FULL) return bitmap
        val targetRatio = if (bitmap.width >= bitmap.height) {
            aspectRatio.value
        } else {
            1f / aspectRatio.value
        }
        val currentRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        if (abs(currentRatio - targetRatio) < 0.03f) return bitmap

        val cropW: Int
        val cropH: Int
        if (currentRatio > targetRatio) {
            cropH = bitmap.height
            cropW = (cropH * targetRatio).roundToInt().coerceIn(1, bitmap.width)
        } else {
            cropW = bitmap.width
            cropH = (cropW / targetRatio).roundToInt().coerceIn(1, bitmap.height)
        }
        val x = (bitmap.width - cropW) / 2
        val y = (bitmap.height - cropH) / 2
        val cropped = Bitmap.createBitmap(bitmap, x, y, cropW, cropH)
        if (cropped !== bitmap) bitmap.recycle()
        return if (cropped.isMutable) cropped else {
            val copy = cropped.copy(Bitmap.Config.ARGB_8888, true)
            cropped.recycle()
            copy
        }
    }

    private fun applyLeicaColorScience(bitmap: Bitmap, look: LeicaLook): Bitmap {
        if (!NativeProcessor.applyLeicaLookSafe(bitmap, look.id)) {
            if (look == LeicaLook.NATURAL) {
                lutProcessor.loadCubeLut("luts/leica_natural.cube")?.let {
                    lutProcessor.applyLut(bitmap, it)
                }
            }
        }
        return bitmap
    }

    companion object {
        /**
         * Returns a matching GPU ColorMatrix for live viewfinder preview of [look].
         */
        fun previewColorMatrix(look: LeicaLook): ColorMatrix {
            val cm = ColorMatrix()
            when (look) {
                LeicaLook.NATURAL -> Unit
                LeicaLook.VIVID -> {
                    cm.setSaturation(1.30f)
                    val contrast = ColorMatrix(
                        floatArrayOf(
                            1.06f, 0f, 0f, 0f, -6f,
                            0f, 1.06f, 0f, 0f, -6f,
                            0f, 0f, 1.06f, 0f, -8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(contrast)
                }
                LeicaLook.LEICA_CLASSIC -> {
                    cm.setSaturation(0.92f)
                    val classic = ColorMatrix(
                        floatArrayOf(
                            1.07f, 0f, 0f, 0f, 2f,
                            0f, 1.06f, 0f, 0f, 0f,
                            0f, 0f, 1.03f, 0f, -4f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(classic)
                }
                LeicaLook.LEICA_MONOCHROM -> {
                    cm.setSaturation(0f)
                    val mono = ColorMatrix(
                        floatArrayOf(
                            1.14f, 0f, 0f, 0f, -12f,
                            0f, 1.14f, 0f, 0f, -12f,
                            0f, 0f, 1.14f, 0f, -12f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(mono)
                }
                LeicaLook.LEICA_CHROME -> {
                    cm.setSaturation(0.80f)
                    val chrome = ColorMatrix(
                        floatArrayOf(
                            1.02f, 0f, 0f, 0f, -4f,
                            0f, 1.04f, 0f, 0f, 2f,
                            0f, 0f, 1.06f, 0f, 5f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(chrome)
                }
                LeicaLook.LEICA_WARM -> {
                    cm.setSaturation(1.08f)
                    val warm = ColorMatrix(
                        floatArrayOf(
                            1.04f, 0f, 0f, 0f, 8f,
                            0f, 1.01f, 0f, 0f, 2f,
                            0f, 0f, 0.96f, 0f, -8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(warm)
                }
            }
            return cm
        }
    }
}
