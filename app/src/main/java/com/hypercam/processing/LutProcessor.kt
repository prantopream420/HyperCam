package com.hypercam.processing

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.floor

/**
 * Loads `.cube` 3D LUT files from `assets/luts/` and applies them to [Bitmap]s
 * via the NDK [NativeProcessor] (with a pure-Kotlin trilinear interpolation fallback).
 */
class LutProcessor(private val context: Context) {

    companion object {
        private const val TAG = "LutProcessor"
    }

    data class Lut3D(
        val size: Int,
        val data: FloatArray
    )

    private val lutCache = mutableMapOf<String, Lut3D>()

    fun loadCubeLut(assetPath: String): Lut3D? {
        lutCache[assetPath]?.let { return it }
        return try {
            context.assets.open(assetPath).use { stream ->
                val reader = BufferedReader(InputStreamReader(stream))
                var lutSize = 0
                val values = ArrayList<Float>()

                reader.forEachLine { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#") ||
                        line.startsWith("TITLE") || line.startsWith("DOMAIN_")
                    ) {
                        return@forEachLine
                    }
                    if (line.startsWith("LUT_3D_SIZE")) {
                        lutSize = line.split(Regex("\\s+")).last().toIntOrNull() ?: 0
                        return@forEachLine
                    }
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 3) {
                        val r = parts[0].toFloatOrNull()
                        val g = parts[1].toFloatOrNull()
                        val b = parts[2].toFloatOrNull()
                        if (r != null && g != null && b != null) {
                            values.add(r.coerceIn(0f, 1f))
                            values.add(g.coerceIn(0f, 1f))
                            values.add(b.coerceIn(0f, 1f))
                        }
                    }
                }

                if (lutSize > 0 && values.size >= lutSize * lutSize * lutSize * 3) {
                    val lut = Lut3D(lutSize, values.toFloatArray())
                    lutCache[assetPath] = lut
                    lut
                } else {
                    Log.w(TAG, "Incomplete LUT in $assetPath (size=$lutSize, floats=${values.size})")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load LUT $assetPath", e)
            null
        }
    }

    fun applyLut(bitmap: Bitmap, lut: Lut3D) {
        if (NativeProcessor.applyLutSafe(bitmap, lut.data, lut.size)) {
            return
        }
        applyLutSoftware(bitmap, lut)
    }

    private fun applyLutSoftware(bitmap: Bitmap, lut: Lut3D) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val n = lut.size
        val maxIdx = (n - 1).toFloat()
        val data = lut.data

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            val r = ((c ushr 16) and 0xFF) / 255f * maxIdx
            val g = ((c ushr 8) and 0xFF) / 255f * maxIdx
            val b = (c and 0xFF) / 255f * maxIdx

            val r0 = floor(r).toInt().coerceIn(0, n - 2)
            val g0 = floor(g).toInt().coerceIn(0, n - 2)
            val b0 = floor(b).toInt().coerceIn(0, n - 2)

            val fr = r - r0
            val fg = g - g0
            val fb = b - b0

            val idx000 = ((b0 * n + g0) * n + r0) * 3
            val idx100 = ((b0 * n + g0) * n + (r0 + 1)) * 3
            val idx010 = ((b0 * n + (g0 + 1)) * n + r0) * 3
            val idx110 = ((b0 * n + (g0 + 1)) * n + (r0 + 1)) * 3
            val idx001 = (((b0 + 1) * n + g0) * n + r0) * 3
            val idx101 = (((b0 + 1) * n + g0) * n + (r0 + 1)) * 3
            val idx011 = (((b0 + 1) * n + (g0 + 1)) * n + r0) * 3
            val idx111 = (((b0 + 1) * n + (g0 + 1)) * n + (r0 + 1)) * 3

            val nr = trilinear(data, idx000, idx100, idx010, idx110, idx001, idx101, idx011, idx111, 0, fr, fg, fb)
            val ng = trilinear(data, idx000, idx100, idx010, idx110, idx001, idx101, idx011, idx111, 1, fr, fg, fb)
            val nb = trilinear(data, idx000, idx100, idx010, idx110, idx001, idx101, idx011, idx111, 2, fr, fg, fb)

            val ir = (nr * 255f).toInt().coerceIn(0, 255)
            val ig = (ng * 255f).toInt().coerceIn(0, 255)
            val ib = (nb * 255f).toInt().coerceIn(0, 255)

            pixels[i] = (a shl 24) or (ir shl 16) or (ig shl 8) or ib
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun trilinear(
        d: FloatArray,
        i000: Int, i100: Int, i010: Int, i110: Int,
        i001: Int, i101: Int, i011: Int, i111: Int,
        ch: Int,
        fr: Float, fg: Float, fb: Float
    ): Float {
        val c00 = d[i000 + ch] * (1 - fr) + d[i100 + ch] * fr
        val c10 = d[i010 + ch] * (1 - fr) + d[i110 + ch] * fr
        val c01 = d[i001 + ch] * (1 - fr) + d[i101 + ch] * fr
        val c11 = d[i011 + ch] * (1 - fr) + d[i111 + ch] * fr
        val c0 = c00 * (1 - fg) + c10 * fg
        val c1 = c01 * (1 - fg) + c11 * fg
        return c0 * (1 - fb) + c1 * fb
    }
}
