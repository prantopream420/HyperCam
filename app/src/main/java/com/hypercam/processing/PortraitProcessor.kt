package com.hypercam.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Hardware depth data extracted from Camera2 ImageFormat.DEPTH16.
 * Depth values are in millimeters (0 = invalid); confidence is [0f..1f].
 */
data class DepthMapData(
    val width: Int,
    val height: Int,
    val depthMm: FloatArray,
    val confidence: FloatArray
)

/**
 * Two-stage DSLR Portrait Mode processor:
 * 1. Live viewfinder: lightweight STREAM_MODE segmentation / AI object tracking
 *    for high-FPS subtle bokeh preview.
 * 2. Post-capture: high-precision pass fusing Camera2 DEPTH16 hardware depth,
 *    ambient lighting metadata, ML Kit human segmentation + AI object/subject
 *    detection, and NDK C++ progressive optical bokeh with natural edge matting.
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

    private val streamObjectDetector by lazy {
        val opts = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(opts)
    }

    private val photoObjectDetector by lazy {
        val opts = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(opts)
    }

    /**
     * Stage 1: Lightweight live viewfinder blur overlay to maintain high frame rates.
     */
    suspend fun createLivePreviewBlurOverlay(
        previewFrame: Bitmap,
        aiEnabled: Boolean = true
    ): Bitmap? {
        val w = previewFrame.width
        val h = previewFrame.height
        val mask = runSegmentation(streamSegmenter, previewFrame)

        if (mask != null) {
            val mw = mask.width
            val mh = mask.height
            val buf = mask.buffer
            buf.rewind()

            val maskPixels = IntArray(mw * mh)
            var humanPixels = 0
            for (i in 0 until mw * mh) {
                val conf = buf.float.coerceIn(0f, 1f)
                if (conf > 0.55f) humanPixels++
                val bgAlpha = ((1f - smoothstep(0.25f, 0.75f, conf)) * 215f).toInt().coerceIn(0, 215)
                maskPixels[i] = bgAlpha shl 24
            }

            if (humanPixels >= (mw * mh * 0.02f)) {
                val blurred = fastSeparableBlur(previewFrame, radius = 4, passes = 1)
                val maskBmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888).apply {
                    setPixels(maskPixels, 0, mw, 0, 0, mw, mh)
                }
                return compositeOverlay(blurred, maskBmp, w, h)
            }
        }

        // AI Toggle Integration: detect pet or primary object in live viewfinder
        if (aiEnabled) {
            val objects = runObjectDetection(streamObjectDetector, previewFrame)
            val primary = pickPrimarySubject(objects, w, h) ?: return null
            val box = primary.boundingBox
            val cx = box.exactCenterX()
            val cy = box.exactCenterY()
            val rx = max(w * 0.14f, box.width() * 0.56f)
            val ry = max(h * 0.14f, box.height() * 0.56f)

            val blurred = fastSeparableBlur(previewFrame, radius = 4, passes = 1)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawBitmap(blurred, 0f, 0f, null)
            blurred.recycle()

            val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                shader = RadialGradient(
                    cx, cy, max(rx, ry),
                    intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), clearPaint)
            return out
        }

        return null
    }

    /**
     * Stage 2: High-precision post-capture optical bokeh combining:
     * - Camera2 DEPTH16 hardware depth map (when available)
     * - Scene ambient lighting factor (from ISO / exposure)
     * - ML Kit human segmentation + AI object/subject detection
     * - NDK C++ progressive Circle-of-Confusion optical bokeh
     */
    suspend fun applyPortraitBokeh(
        source: Bitmap,
        depthMap: DepthMapData? = null,
        ambientLightFactor: Float = 1.0f,
        aiEnabled: Boolean = true,
        focusDistance: Float? = null,
        blurRadius: Float = 0.82f
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 64 || h < 64) return source

        // 1. Run ML Kit segmentation on a 1024px-max-edge copy for clean edge masks
        val segScale = max(w, h) / 1024f
        val segW = if (segScale > 1f) (w / segScale).toInt().coerceAtLeast(128) else w
        val segH = if (segScale > 1f) (h / segScale).toInt().coerceAtLeast(128) else h
        val segInput = if (segW != w) Bitmap.createScaledBitmap(source, segW, segH, true) else source

        val mask = runSegmentation(photoSegmenter, segInput)
        val detectedObjects = if (aiEnabled) runObjectDetection(photoObjectDetector, segInput) else emptyList()
        if (segInput !== source) segInput.recycle()

        var maskW = 128
        var maskH = 128
        var subjGrid: FloatArray? = null
        var hasHuman = false

        if (mask != null) {
            maskW = mask.width
            maskH = mask.height
            val buf = mask.buffer
            buf.rewind()
            val grid = FloatArray(maskW * maskH)
            var humanCount = 0
            for (i in grid.indices) {
                val c = buf.float.coerceIn(0f, 1f)
                grid[i] = c
                if (c > 0.55f) humanCount++
            }
            if (humanCount >= (maskW * maskH * 0.015f)) {
                hasHuman = true
                subjGrid = grid
            }
        }

        // 2. AI Subject Detection fallback/calibration for pets or general objects
        val primaryObj = if (aiEnabled) pickPrimarySubject(detectedObjects, segW, segH) else null
        var calibratedBlur = blurRadius
        var subjectCenterX = 0.5f
        var subjectCenterY = 0.45f

        if (!hasHuman && primaryObj != null) {
            maskW = 128
            maskH = 128
            subjGrid = buildObjectSubjectMask(primaryObj, segW, segH, maskW, maskH)
            subjectCenterX = (primaryObj.boundingBox.exactCenterX() / segW).coerceIn(0.1f, 0.9f)
            subjectCenterY = (primaryObj.boundingBox.exactCenterY() / segH).coerceIn(0.1f, 0.9f)
            val areaRatio = (primaryObj.boundingBox.width().toFloat() * primaryObj.boundingBox.height()) /
                max(1f, segW.toFloat() * segH)
            // Larger/closer subject -> shallower DoF
            calibratedBlur = (blurRadius * (0.85f + areaRatio * 0.8f)).coerceIn(0.55f, 1.15f)
        } else if (primaryObj != null) {
            subjectCenterX = (primaryObj.boundingBox.exactCenterX() / segW).coerceIn(0.1f, 0.9f)
            subjectCenterY = (primaryObj.boundingBox.exactCenterY() / segH).coerceIn(0.1f, 0.9f)
        }

        if (subjGrid == null) {
            return applyRadialFallbackBokeh(source, blurRadius)
        }

        // 3. Build continuous normalized depth map (0 = near, 1 = far) and focalDepth
        val depthW: Int
        val depthH: Int
        val normDepth: FloatArray
        val focalDepth: Float

        if (depthMap != null && depthMap.width >= 8 && depthMap.height >= 8) {
            depthW = depthMap.width
            depthH = depthMap.height
            val built = buildNormalizedHardwareDepth(depthMap, subjGrid, maskW, maskH)
            normDepth = built.first
            focalDepth = built.second
        } else {
            depthW = maskW
            depthH = maskH
            val built = synthesizeDepthMap(subjGrid, maskW, maskH, subjectCenterX, subjectCenterY, focusDistance)
            normDepth = built.first
            focalDepth = built.second
        }

        // 4. Execute high-precision progressive optical bokeh in NDK C++
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val nativeOk = NativeProcessor.applyProgressiveBokehSafe(
            bitmap = output,
            depthMap = normDepth,
            depthW = depthW,
            depthH = depthH,
            subjMask = subjGrid,
            maskW = maskW,
            maskH = maskH,
            focalDepth = focalDepth,
            blurStrength = calibratedBlur,
            ambientLightFactor = ambientLightFactor.coerceIn(0.2f, 2.0f)
        )
        if (nativeOk) {
            return output
        }
        output.recycle()

        // Kotlin fallback if native library is unavailable
        return applyKotlinTwoTierBokeh(source, subjGrid, maskW, maskH, calibratedBlur)
    }

    private fun buildNormalizedHardwareDepth(
        depthMap: DepthMapData,
        subjGrid: FloatArray,
        maskW: Int,
        maskH: Int
    ): Pair<FloatArray, Float> {
        val dw = depthMap.width
        val dh = depthMap.height
        val out = FloatArray(dw * dh)
        val subjectDepths = ArrayList<Float>()
        var minValid = Float.MAX_VALUE
        var maxValid = 0f

        for (y in 0 until dh) {
            val my = (y * maskH / dh).coerceIn(0, maskH - 1)
            for (x in 0 until dw) {
                val mx = (x * maskW / dw).coerceIn(0, maskW - 1)
                val idx = y * dw + x
                val mm = depthMap.depthMm[idx]
                val conf = depthMap.confidence[idx]
                if (mm > 50f && mm < 20000f && conf > 0.25f) {
                    if (mm < minValid) minValid = mm
                    if (mm > maxValid) maxValid = mm
                    if (subjGrid[my * maskW + mx] > 0.65f) {
                        subjectDepths.add(mm)
                    }
                }
            }
        }

        if (maxValid <= minValid + 10f) {
            return synthesizeDepthMap(subjGrid, maskW, maskH, 0.5f, 0.45f, null)
        }

        subjectDepths.sort()
        val focalMm = if (subjectDepths.isNotEmpty()) {
            subjectDepths[subjectDepths.size / 2]
        } else {
            (minValid + maxValid) * 0.35f
        }
        val span = max(400f, maxValid - minValid)
        val focalNorm = ((focalMm - minValid) / span).coerceIn(0.05f, 0.85f)

        for (y in 0 until dh) {
            val my = (y * maskH / dh).coerceIn(0, maskH - 1)
            for (x in 0 until dw) {
                val mx = (x * maskW / dw).coerceIn(0, maskW - 1)
                val idx = y * dw + x
                val mm = depthMap.depthMm[idx]
                val conf = depthMap.confidence[idx]
                val synth = if (subjGrid[my * maskW + mx] > 0.55f) focalNorm else 0.85f
                out[idx] = if (mm > 50f && mm < 20000f && conf > 0.25f) {
                    ((mm - minValid) / span).coerceIn(0f, 1f)
                } else {
                    synth
                }
            }
        }
        return out to focalNorm
    }

    private fun synthesizeDepthMap(
        subjGrid: FloatArray,
        mw: Int,
        mh: Int,
        cx: Float,
        cy: Float,
        focusDistance: Float?
    ): Pair<FloatArray, Float> {
        val focalDepth = if (focusDistance != null && focusDistance > 0f) {
            (0.18f + (1f / (focusDistance + 1f)) * 0.2f).coerceIn(0.15f, 0.45f)
        } else {
            0.22f
        }
        val depth = FloatArray(mw * mh)
        for (y in 0 until mh) {
            val ny = y.toFloat() / max(1, mh - 1)
            // Ground plane near bottom is closer than upper background
            val planeDepth = (1.0f - ny * 0.48f).coerceIn(0.45f, 1.0f)
            for (x in 0 until mw) {
                val nx = x.toFloat() / max(1, mw - 1)
                val idx = y * mw + x
                val subj = subjGrid[idx]
                val radial = sqrt((nx - cx) * (nx - cx) + (ny - cy) * (ny - cy)).coerceIn(0f, 1f)
                val bgDepth = (planeDepth * 0.72f + radial * 0.35f).coerceIn(focalDepth + 0.12f, 1.0f)
                depth[idx] = focalDepth * subj + bgDepth * (1f - subj)
            }
        }
        return depth to focalDepth
    }

    private fun buildObjectSubjectMask(
        obj: DetectedObject,
        imgW: Int,
        imgH: Int,
        maskW: Int,
        maskH: Int
    ): FloatArray {
        val box = obj.boundingBox
        val cx = (box.exactCenterX() / imgW).coerceIn(0f, 1f)
        val cy = (box.exactCenterY() / imgH).coerceIn(0f, 1f)
        val rx = max(0.08f, (box.width().toFloat() / imgW) * 0.52f)
        val ry = max(0.08f, (box.height().toFloat() / imgH) * 0.52f)

        val grid = FloatArray(maskW * maskH)
        for (y in 0 until maskH) {
            val ny = y.toFloat() / max(1, maskH - 1)
            val dy = (ny - cy) / ry
            for (x in 0 until maskW) {
                val nx = x.toFloat() / max(1, maskW - 1)
                val dx = (nx - cx) / rx
                val dist = sqrt(dx * dx + dy * dy)
                grid[y * maskW + x] = (1f - smoothstep(0.65f, 1.15f, dist)).coerceIn(0f, 1f)
            }
        }
        return grid
    }

    private fun pickPrimarySubject(
        objects: List<DetectedObject>,
        imgW: Int,
        imgH: Int
    ): DetectedObject? {
        if (objects.isEmpty()) return null
        val cx = imgW * 0.5f
        val cy = imgH * 0.5f
        val maxDiag = sqrt(cx * cx + cy * cy).coerceAtLeast(1f)
        return objects.maxByOrNull { obj ->
            val area = obj.boundingBox.width().toFloat() * obj.boundingBox.height()
            val areaNorm = area / max(1f, imgW.toFloat() * imgH)
            val dist = sqrt(
                (obj.boundingBox.exactCenterX() - cx).pow(2) +
                    (obj.boundingBox.exactCenterY() - cy).pow(2)
            ) / maxDiag
            areaNorm * 2.0f + (1f - dist) * 0.6f
        }
    }

    private fun compositeOverlay(blurred: Bitmap, maskBmp: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(blurred, 0f, 0f, null)
        val xferPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        canvas.drawBitmap(maskBmp, null, android.graphics.Rect(0, 0, w, h), xferPaint)
        blurred.recycle()
        maskBmp.recycle()
        return out
    }

    private suspend fun applyKotlinTwoTierBokeh(
        source: Bitmap,
        confGrid: FloatArray,
        mw: Int,
        mh: Int,
        blurRadius: Float
    ): Bitmap {
        val w = source.width
        val h = source.height
        val nearScale = if (w > 2400) 4 else 2
        val farScale = if (w > 2400) 8 else 4

        val nearSmall = Bitmap.createScaledBitmap(source, (w / nearScale).coerceAtLeast(32), (h / nearScale).coerceAtLeast(32), true)
        val nearBlur = fastSeparableBlur(nearSmall, radius = (blurRadius * 7).toInt().coerceIn(3, 10), passes = 2)
        nearSmall.recycle()

        val farSmall = Bitmap.createScaledBitmap(source, (w / farScale).coerceAtLeast(32), (h / farScale).coerceAtLeast(32), true)
        val farBlur = fastSeparableBlur(farSmall, radius = (blurRadius * 13).toInt().coerceIn(6, 18), passes = 3)
        farSmall.recycle()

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

        val sxScale = (mw - 1).toFloat() / max(1, w - 1)
        val syScale = (mh - 1).toFloat() / max(1, h - 1)

        for (y in 0 until h) {
            val gy = (y * syScale).coerceIn(0f, (mh - 1).toFloat())
            val y0 = gy.toInt()
            val y1 = min(y0 + 1, mh - 1)
            val fy = gy - y0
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

                val subjAlpha = smoothstep(0.28f, 0.72f, conf)
                if (subjAlpha >= 0.995f) continue

                val idx = rowOff + x
                val s = srcPx[idx]
                val n = nearPx[idx]
                val f = farPx[idx]

                val farMix = ((1f - subjAlpha) * depthFactor).coerceIn(0f, 1f)
                val bgR = ((n ushr 16) and 0xFF) * (1f - farMix) + ((f ushr 16) and 0xFF) * farMix
                val bgG = ((n ushr 8) and 0xFF) * (1f - farMix) + ((f ushr 8) and 0xFF) * farMix
                val bgB = (n and 0xFF) * (1f - farMix) + (f and 0xFF) * farMix

                val rr = (((s ushr 16) and 0xFF) * subjAlpha + bgR * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                val rg = (((s ushr 8) and 0xFF) * subjAlpha + bgG * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                val rb = ((s and 0xFF) * subjAlpha + bgB * (1f - subjAlpha)).toInt().coerceIn(0, 255)
                srcPx[idx] = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(srcPx, 0, w, 0, 0, w, h)
        }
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

    private suspend fun runObjectDetection(
        detector: com.google.mlkit.vision.objects.ObjectDetector,
        bitmap: Bitmap
    ): List<DetectedObject> = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        detector.process(image)
            .addOnSuccessListener { objects ->
                if (cont.isActive) cont.resume(objects)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Object detection failed", e)
                if (cont.isActive) cont.resume(emptyList())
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
