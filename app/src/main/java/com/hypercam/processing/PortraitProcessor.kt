package com.hypercam.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Human-aware DSLR Portrait Mode processor powered by ML Kit Selfie Segmentation.
 *
 * - Live viewfinder: fast STREAM_MODE human segmentation returning a blurred
 *   background overlay with transparent subject cutout.
 * - Post-capture: SINGLE_IMAGE_MODE high-accuracy segmentation with multi-stage
 *   depth-graduated DSLR bokeh, specular highlight bloom, and edge feathering.
 */
class PortraitProcessor {

    companion object {
        private const val TAG = "PortraitProcessor"
    }

    private val streamSegmenter by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .build()
        Segmentation.getClient(opts)
    }

    private val photoSegmenter by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        Segmentation.getClient(opts)
    }

    /**
     * Generates a live blurred background overlay for the viewfinder where detected
     * human subjects are cut out (transparent). Returns null if no human is detected.
     */
    suspend fun createLivePreviewBlurOverlay(previewFrame: Bitmap): Bitmap? {
        val mask = runSegmentation(streamSegmenter, previewFrame) ?: return null
        val mw = mask.width
        val mh = mask.height
        val buf = mask.buffer
        buf.rewind()

        val maskPixels = IntArray(mw * mh)
        var humanPixels = 0
        for (i in 0 until mw * mh) {
            val conf = buf.float.coerceIn(0f, 1f)
            if (conf > 0.55f) humanPixels++
            // Background alpha = 1 - conf (0 = human -> transparent, 255 = background -> blurred)
            val bgAlpha = ((1f - smoothstep(0.25f, 0.75f, conf)) * 255f).toInt().coerceIn(0, 255)
            maskPixels[i] = bgAlpha shl 24
        }

        // Only apply live blur when a human subject is actually present (>2% of frame)
        if (humanPixels < (mw * mh * 0.02f)) {
            return null
        }

        val blurred = fastSeparableBlur(previewFrame, radius = 6, passes = 2)
        val maskBmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply {
            setPixels(maskPixels, 0, mw, 0, 0, mw, mh)
        }

        val out = Bitmap.createBitmap(previewFrame.width, previewFrame.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(blurred, 0f, 0f, null)
        val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        canvas.drawBitmap(
            maskBmp,
            null,
            android.graphics.Rect(0, 0, previewFrame.width, previewFrame.height),
            xferPaint
        )
        blurred.recycle()
        maskBmp.recycle()
        return out
    }

    /**
     * Full-resolution DSLR-level portrait bokeh with human detection,
     * distance/lighting-aware specular bloom, and smooth edge feathering.
     */
    suspend fun applyPortraitBokeh(source: Bitmap, blurRadius: Float = 0.78f): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 64 || h < 64) return source

        // Run ML Kit segmentation on a 1024px-max-edge copy for accurate subject boundaries
        val segScale = max(w, h) / 1024f
        val segW = if (segScale > 1f) (w / segScale).toInt().coerceAtLeast(128) else w
        val segH = if (segScale > 1f) (h / segScale).toInt().coerceAtLeast(128) else h
        val segInput = if (segW != w) Bitmap.createScaledBitmap(source, segW, segH, true) else source
        val mask = runSegmentation(photoSegmenter, segInput)
        if (segInput !== source) segInput.recycle()

        if (mask == null) {
            return applyRadialFallbackBokeh(source, blurRadius)
        }

        val mw = mask.width
        val mh = mask.height
        val buf = mask.buffer
        buf.rewind()
        val confGrid = FloatArray(mw * mh)
        var humanCount = 0
        for (i in confGrid.indices) {
            val c = buf.float.coerceIn(0f, 1f)
            confGrid[i] = c
            if (c > 0.55f) humanCount++
        }

        if (humanCount < (mw * mh * 0.015f)) {
            return applyRadialFallbackBokeh(source, blurRadius)
        }

        // Build two-tier optical bokeh background (near-field & far-field with specular bloom)
        val nearScale = if (w > 2400) 4 else 2
        val farScale = if (w > 2400) 8 else 4

        val nearSmall = Bitmap.createScaledBitmap(source, (w / nearScale).coerceAtLeast(32), (h / nearScale).coerceAtLeast(32), true)
        val nearBlur = fastSeparableBlur(nearSmall, radius = (blurRadius * 7).toInt().coerceIn(3, 10), passes = 2)
        nearSmall.recycle()

        val farSmall = Bitmap.createScaledBitmap(source, (w / farScale).coerceAtLeast(32), (h / farScale).coerceAtLeast(32), true)
        val farBloom = applySpecularBloom(farSmall)
        farSmall.recycle()
        val farBlur = fastSeparableBlur(farBloom, radius = (blurRadius * 13).toInt().coerceIn(6, 18), passes = 3)
        farBloom.recycle()

        val nearFull = Bitmap.createScaledBitmap(nearBlur, w, h, true)
        val farFull = Bitmap.createScaledBitmap(farBlur, w, h, true)
        nearBlur.recycle()
        farBlur.recycle()

        val srcPx = IntArray(w * h)
        val nearPx = IntArray(w * h)
        val farPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)
        nearFull.getPixels(nearPx, 0, w, 0, 0, w, h)
        farFull.getPixels(farPx, 0, w, 0, 0, w, h)
        nearFull.recycle()
        farFull.recycle()

        // Blend foreground, near-blur, and far-blur based on bilinear mask + vertical depth gradient
        val sxScale = (mw - 1).toFloat() / max(1, w - 1)
        val syScale = (mh - 1).toFloat() / max(1, h - 1)

        for (y in 0 until h) {
            val gy = (y * syScale).coerceIn(0f, (mh - 1).toFloat())
            val y0 = gy.toInt()
            val y1 = min(y0 + 1, mh - 1)
            val fy = gy - y0
            // Upper background tends to be farther away than lower foreground ground plane
            val depthFactor = (1.0f - (y.toFloat() / h) * 0.45f).coerceIn(0.45f, 1.0f)
            val rowOff = y * w

            for (x in 0 until w) {
                val gx = (x * sxScale).coerceIn(0f, (mw - 1).toFloat())
                val x0 = gx.toInt()
                val x1 = min(x0 + 1, mw - 1)
                val fx = gx - x0

                val c00 = confGrid[y0 * mw + x0]
                val c10 = confGrid[y0 * mw + x1]
                val c01 = confGrid[y1 * mw + x0]
                val c11 = confGrid[y1 * mw + x1]
                val conf = (c00 * (1f - fx) + c10 * fx) * (1f - fy) +
                    (c01 * (1f - fx) + c11 * fx) * fy

                // Subject alpha: 1 = sharp human subject, 0 = background
                val subjAlpha = smoothstep(0.28f, 0.72f, conf)
                if (subjAlpha >= 0.995f) continue

                val idx = rowOff + x
                val s = srcPx[idx]
                val n = nearPx[idx]
                val f = farPx[idx]

                // Mix near and far bokeh based on background depth
                val farMix = ((1f - subjAlpha) * depthFactor).coerceIn(0f, 1f)
                val bgR = ((n ushr 16) and 0xFF) * (1f - farMix) + ((f ushr 16) and 0xFF) * farMix
                val bgG = ((n ushr 8) and 0xFF) * (1f - farMix) + ((f ushr 8) and 0xFF) * farMix
                val bgB = (n and 0xFF) * (1f - farMix) + (f and 0xFF) * farMix

                val sr = (s ushr 16) and 0xFF
                val sg = (s ushr 8) and 0xFF
                val sb = s and 0xFF

                val rr = (sr * subjAlpha + bgR * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                val rg = (sg * subjAlpha + bgG * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                val rb = (sb * subjAlpha + bgB * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                srcPx[idx] = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(srcPx, 0, w, 0, 0, w, h)
        return out
    }

    private suspend fun runSegmentation(
        segmenter: com.google.mlkit.vision.segmentation.Segmenter,
        bitmap: Bitmap
    ): SegmentationMask? = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        segmenter.process(image)
            .addOnSuccessListener { mask ->
                if (cont.isActive) cont.resume(mask)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Segmentation failed", e)
                if (cont.isActive) cont.resume(null)
            }
    }

    private fun applySpecularBloom(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            if (lum > 205f) {
                val boost = 1f + ((lum - 205f) / 50f).pow(1.4f) * 0.25f
                val nr = (r * boost).toInt().coerceIn(0, 255)
                val ng = (g * boost).toInt().coerceIn(0, 255)
                val nb = (b * boost).toInt().coerceIn(0, 255)
                px[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    private fun applyRadialFallbackBokeh(source: Bitmap, blurRadius: Float): Bitmap {
        val w = source.width
        val h = source.height
        val scale = if (w > 2500) 8 else 5
        val small = Bitmap.createScaledBitmap(source, (w / scale).coerceAtLeast(16), (h / scale).coerceAtLeast(16), true)
        val blurredSmall = fastSeparableBlur(small, (blurRadius * 8).toInt().coerceIn(3, 12), passes = 2)
        small.recycle()

        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val cx = w * 0.5f
        val cy = h * 0.44f
        val innerR = min(w, h) * 0.24f
        val outerR = min(w, h) * 0.56f

        val layerCount = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
        canvas.drawBitmap(blurredSmall, null, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        blurredSmall.recycle()

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            shader = RadialGradient(
                cx, cy, outerR,
                intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, innerR / outerR, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), maskPaint)
        canvas.restoreToCount(layerCount)
        return result
    }

    private fun fastSeparableBlur(src: Bitmap, radius: Int, passes: Int = 2): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        val tmp = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val div = radius * 2 + 1

        repeat(passes) {
            for (y in 0 until h) {
                val row = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (k in -radius..radius) {
                    val c = pixels[row + k.coerceIn(0, w - 1)]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val prev = pixels[row + (x - radius).coerceIn(0, w - 1)]
                    val next = pixels[row + (x + radius + 1).coerceIn(0, w - 1)]
                    rSum += ((next ushr 16) and 0xFF) - ((prev ushr 16) and 0xFF)
                    gSum += ((next ushr 8) and 0xFF) - ((prev ushr 8) and 0xFF)
                    bSum += (next and 0xFF) - (prev and 0xFF)
                }
            }

            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (k in -radius..radius) {
                    val c = tmp[k.coerceIn(0, h - 1) * w + x]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val prev = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                    val next = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                    rSum += ((next ushr 16) and 0xFF) - ((prev ushr 16) and 0xFF)
                    gSum += ((next ushr 8) and 0xFF) - ((prev ushr 8) and 0xFF)
                    bSum += (next and 0xFF) - (prev and 0xFF)
                }
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
