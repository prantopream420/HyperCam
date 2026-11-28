package com.hypercam.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.hypercam.camera.AspectRatio
import com.hypercam.camera.CameraMode
import com.hypercam.camera.CaptureConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Orchestrates HyperOS-style multi-stage computational photography pipeline:
 * Decode & Orient → Auto/HDR Enhancement → Leica Color Science (NDK/LUT) →
 * Mode-specific processing (Portrait bokeh / Night denoise) → Sharpening → Watermark.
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
    private val portraitProcessor = PortraitProcessor()

    suspend fun processPhoto(
        imageData: ByteArray,
        sensorOrientation: Int = 90,
        mode: CameraMode = CameraMode.PHOTO,
        config: CaptureConfig = CaptureConfig.AUTO,
        leicaLook: LeicaLook = LeicaLook.NATURAL,
        hdrEnabled: Boolean = false,
        aiEnabled: Boolean = true,
        aspectRatio: AspectRatio = AspectRatio.RATIO_4_3,
        watermarkEnabled: Boolean = true,
        exifSummary: Map<String, String>? = null
    ): Bitmap = withContext(Dispatchers.Default) {
        var bitmap = decodeToBitmap(imageData)
        bitmap = cropToAspectRatio(bitmap, aspectRatio)

        val isHighRes = bitmap.width.toLong() * bitmap.height.toLong() > 25_000_000L

        if (hdrEnabled || mode == CameraMode.NIGHT || aiEnabled) {
            bitmap = applyAutoEnhancements(
                bitmap,
                isNight = mode == CameraMode.NIGHT,
                isHdr = hdrEnabled,
                isAi = aiEnabled,
                skipHeavyNr = isHighRes
            )
        }

        bitmap = applyLeicaColorScience(bitmap, leicaLook)

        if (mode == CameraMode.PORTRAIT) {
            val bokeh = portraitProcessor.applyPortraitBokeh(bitmap)
            if (bokeh !== bitmap) {
                bitmap.recycle()
                bitmap = bokeh
            }
        }

        if (!isHighRes) {
            bitmap = applyFinalSharpening(bitmap)
        }

        if (watermarkEnabled) {
            val watermarked = watermarkEngine.applyWatermark(
                bitmap,
                WatermarkEngine.WatermarkConfig(enabled = true),
                exifSummary
            )
            if (watermarked !== bitmap) {
                bitmap.recycle()
                bitmap = watermarked
            }
        }

        bitmap
    }

    private fun decodeToBitmap(data: ByteArray): Bitmap {
        val exifOrientation = try {
            val exif = ExifInterface(ByteArrayInputStream(data))
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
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
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return decoded
        }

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

    private fun applyAutoEnhancements(
        bitmap: Bitmap,
        isNight: Boolean,
        isHdr: Boolean,
        isAi: Boolean,
        skipHeavyNr: Boolean
    ): Bitmap {
        val brightness = when {
            isNight -> 0.07f
            isHdr -> 0.02f
            else -> 0.01f
        }
        val contrast = when {
            isNight -> 1.12f
            isHdr -> 1.08f
            isAi -> 1.05f
            else -> 1.0f
        }
        val saturation = when {
            isNight -> 1.08f
            isAi -> 1.06f
            else -> 1.03f
        }
        val nr = when {
            skipHeavyNr -> 0f
            isNight -> 0.50f
            isHdr -> 0.15f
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
            // Fallback to .cube LUT if native library wasn't loaded
            if (look == LeicaLook.NATURAL) {
                lutProcessor.loadCubeLut("luts/leica_natural.cube")?.let {
                    lutProcessor.applyLut(bitmap, it)
                }
            }
        }
        return bitmap
    }

    private fun applyFinalSharpening(bitmap: Bitmap): Bitmap {
        NativeProcessor.processImageSafe(
            bitmap = bitmap,
            brightness = 0f,
            contrast = 1.0f,
            saturation = 1.0f,
            sharpness = 0.25f,
            noiseReduction = 0f
        )
        return bitmap
    }
}
