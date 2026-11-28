package com.hypercam.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.hypercam.camera.AspectRatio
import com.hypercam.camera.CameraMode
import com.hypercam.camera.CaptureConfig
import com.hypercam.settings.ColorProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Orchestrates HyperOS-style computational photography pipeline:
 * Decode & EXIF-Orient → Front Mirror → Aspect Crop → Balanced HDR/Night/AI →
 * Leica Color Science (NDK/LUT) → ML Kit DSLR Portrait Bokeh → Display P3 → Watermark.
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
        exifSummary: Map<String, String>? = null
    ): Bitmap = withContext(Dispatchers.Default) {
        var bitmap = decodeToBitmap(imageData, mirrorHorizontally = isFrontCamera && mirrorFront)
        bitmap = cropToAspectRatio(bitmap, aspectRatio)

        val isHighRes = bitmap.width.toLong() * bitmap.height.toLong() > 25_000_000L

        // Only apply tone/NR adjustments when Night or HDR is active (keep Photo/Pro real-life neutral)
        if (hdrEnabled || mode == CameraMode.NIGHT) {
            bitmap = applyBalancedEnhancements(
                bitmap = bitmap,
                isNight = mode == CameraMode.NIGHT,
                isHdr = hdrEnabled,
                skipHeavyNr = isHighRes
            )
        } else if (aiEnabled && leicaLook == LeicaLook.NATURAL) {
            // Ultra-subtle real-life depth without brightening or oversharpening
            NativeProcessor.processImageSafe(
                bitmap = bitmap,
                brightness = 0f,
                contrast = 1.02f,
                saturation = 1.03f,
                sharpness = 0f,
                noiseReduction = 0f
            )
        }

        if (leicaLook != LeicaLook.NATURAL) {
            applyLeicaColorScience(bitmap, leicaLook)
        }

        if (mode == CameraMode.PORTRAIT) {
            val bokeh = portraitProcessor.applyPortraitBokeh(bitmap)
            if (bokeh !== bitmap) {
                bitmap.recycle()
                bitmap = bokeh
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && colorProfile == ColorProfile.DISPLAY_P3) {
            runCatching { bitmap.setColorSpace(ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) }
        }

        if (watermarkEnabled) {
            val watermarked = watermarkEngine.applyWatermark(
                bitmap,
                WatermarkEngine.WatermarkConfig(enabled = true, style = watermarkStyle),
                exifSummary
            )
            if (watermarked !== bitmap) {
                bitmap.recycle()
                bitmap = watermarked
            }
        }

        bitmap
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

    private fun applyBalancedEnhancements(
        bitmap: Bitmap,
        isNight: Boolean,
        isHdr: Boolean,
        skipHeavyNr: Boolean
    ): Bitmap {
        // Never boost brightness above 0 in daylight/HDR so highlights stay natural
        val brightness = if (isNight) 0.03f else 0.0f
        val contrast = when {
            isNight -> 1.06f
            isHdr -> 1.03f
            else -> 1.0f
        }
        val saturation = if (isNight) 1.04f else 1.02f
        val nr = when {
            skipHeavyNr -> 0f
            isNight -> 0.45f
            isHdr -> 0.12f
            else -> 0f
        }
        NativeProcessor.processImageSafe(
            bitmap = bitmap,
            brightness = brightness,
            contrast = contrast,
            saturation = saturation,
            sharpness = 0.0f,
            noiseReduction = nr
        )
        return bitmap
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
