package com.hypercam.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.min

/**
 * Software Portrait Mode processor.
 *
 * Uses downscaled separable box-blur + Skia hardware-accelerated radial gradient
 * compositing for fast, smooth bokeh on 12MP–50MP captures.
 */
class PortraitProcessor {

    /**
     * Apply simulated shallow depth-of-field bokeh to [source].
     *
     * @param blurRadius  Strength in [0.0f, 1.0f].
     */
    fun applyPortraitBokeh(source: Bitmap, blurRadius: Float = 0.65f): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 64 || h < 64) return source

        // Downscale for fast, smooth background bokeh generation
        val scale = if (w > 2500) 8 else 5
        val bw = (w / scale).coerceAtLeast(16)
        val bh = (h / scale).coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(source, bw, bh, true)
        val blurredSmall = fastBoxBlur(small, (blurRadius * 7).toInt().coerceIn(2, 10))
        small.recycle()

        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)

        // Draw blurred background onto an offscreen layer masked with a radial gradient
        val cx = w * 0.5f
        val cy = h * 0.44f
        val innerR = min(w, h) * 0.24f
        val outerR = min(w, h) * 0.55f

        val layerCount = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
        val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            blurredSmall,
            null,
            android.graphics.Rect(0, 0, w, h),
            blurPaint
        )
        blurredSmall.recycle()

        // Erase center subject region smoothly so foreground stays tack-sharp
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            shader = RadialGradient(
                cx,
                cy,
                outerR,
                intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, innerR / outerR, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), maskPaint)
        canvas.restoreToCount(layerCount)

        return result
    }

    private fun fastBoxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        val tmp = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val div = radius * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val sx = (x + k).coerceIn(0, w - 1)
                    val c = pixels[row + sx]
                    r += (c ushr 16) and 0xFF
                    g += (c ushr 8) and 0xFF
                    b += c and 0xFF
                }
                tmp[row + x] = (0xFF shl 24) or ((r / div) shl 16) or ((g / div) shl 8) or (b / div)
            }
        }

        for (x in 0 until w) {
            for (y in 0 until h) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val sy = (y + k).coerceIn(0, h - 1)
                    val c = tmp[sy * w + x]
                    r += (c ushr 16) and 0xFF
                    g += (c ushr 8) and 0xFF
                    b += c and 0xFF
                }
                pixels[y * w + x] = (0xFF shl 24) or ((r / div) shl 16) or ((g / div) shl 8) or (b / div)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }
}
