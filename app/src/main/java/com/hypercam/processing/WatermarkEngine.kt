package com.hypercam.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * HyperOS 4 / Leica-style bottom-frame watermark engine.
 *
 * Renders a crisp white Leica-inspired frame or translucent overlay bar with
 * device model, Leica red-dot emblem, focal length, aperture, ISO, shutter speed,
 * and timestamp.
 */
class WatermarkEngine(private val context: Context) {

    data class WatermarkConfig(
        val enabled: Boolean = true,
        val showDeviceName: Boolean = true,
        val showDateTime: Boolean = true,
        val showLocation: Boolean = false,
        val showLogo: Boolean = true,
        val customText: String = "",
        val position: Position = Position.BOTTOM_LEFT,
        val style: Style = Style.LEICA
    )

    enum class Position { BOTTOM_LEFT, BOTTOM_RIGHT, BOTTOM_CENTER }
    enum class Style { LEICA, MINIMAL, CLASSIC }

    fun applyWatermark(
        source: Bitmap,
        config: WatermarkConfig,
        exifData: Map<String, String>? = null
    ): Bitmap {
        if (!config.enabled) return source

        return when (config.style) {
            Style.LEICA -> drawLeicaFrameWatermark(source, config, exifData)
            Style.MINIMAL, Style.CLASSIC -> drawOverlayWatermark(source, config, exifData)
        }
    }

    private fun drawLeicaFrameWatermark(
        source: Bitmap,
        config: WatermarkConfig,
        exifData: Map<String, String>?
    ): Bitmap {
        val barHeight = (source.height * 0.085f).toInt().coerceAtLeast(88)
        val out = Bitmap.createBitmap(source.width, source.height + barHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Draw original image on top
        canvas.drawBitmap(source, 0f, 0f, null)

        // Pure white Leica-style bottom frame
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRect(
            0f,
            source.height.toFloat(),
            source.width.toFloat(),
            (source.height + barHeight).toFloat(),
            bgPaint
        )

        val padX = source.width * 0.04f
        val centerY = source.height + barHeight / 2f

        val deviceTitle = config.customText.ifBlank {
            "${Build.MANUFACTURER.uppercase(Locale.US)} ${Build.MODEL}"
        }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111111")
            textSize = barHeight * 0.27f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#666666")
            textSize = barHeight * 0.20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        // Left side: Device name + LEICA subtitle
        if (config.showDeviceName) {
            canvas.drawText(deviceTitle, padX, centerY - barHeight * 0.05f, titlePaint)
        }
        val dateStr = if (config.showDateTime) {
            SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.US).format(Date())
        } else ""
        if (dateStr.isNotEmpty()) {
            canvas.drawText(dateStr, padX, centerY + barHeight * 0.23f, subPaint)
        }

        // Right side: Leica Red Dot + Camera EXIF telemetry
        val focal = exifData?.get("focal") ?: "23mm"
        val aperture = exifData?.get("aperture") ?: "f/1.9"
        val shutter = exifData?.get("shutter") ?: "1/125s"
        val iso = exifData?.get("iso") ?: "ISO100"
        val specsText = "$focal  $aperture  $shutter  $iso"

        val specsWidth = titlePaint.measureText(specsText)
        val rightEdge = source.width - padX

        val specsPaint = Paint(titlePaint).apply {
            textSize = barHeight * 0.22f
            color = Color.parseColor("#222222")
        }
        val measuredSpecs = specsPaint.measureText(specsText)
        canvas.drawText(specsText, rightEdge - measuredSpecs, centerY + barHeight * 0.07f, specsPaint)

        if (config.showLogo) {
            val dotRadius = barHeight * 0.14f
            val dotCenterX = rightEdge - measuredSpecs - dotRadius * 2.2f
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E60012")
                style = Paint.Style.FILL
            }
            canvas.drawCircle(dotCenterX, centerY, dotRadius, dotPaint)

            // Vertical divider between red dot and specs
            val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#CCCCCC")
                strokeWidth = 2f
            }
            val divX = rightEdge - measuredSpecs - dotRadius * 0.9f
            canvas.drawLine(divX, centerY - barHeight * 0.22f, divX, centerY + barHeight * 0.22f, divPaint)
        }

        return out
    }

    private fun drawOverlayWatermark(
        source: Bitmap,
        config: WatermarkConfig,
        exifData: Map<String, String>?
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val pad = source.width * 0.04f
        val textSizeMain = (source.height * 0.022f).coerceAtLeast(24f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 255, 255, 255)
            textSize = textSizeMain
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }

        val subPaint = Paint(paint).apply {
            textSize = textSizeMain * 0.78f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            color = Color.argb(200, 240, 240, 240)
        }

        val topLine = buildString {
            if (config.showDeviceName) {
                append(config.customText.ifBlank { "Shot on HyperCam | LEICA" })
            }
        }
        val bottomLine = buildString {
            val focal = exifData?.get("focal") ?: "23mm"
            val iso = exifData?.get("iso") ?: "ISO100"
            append("$focal • $iso")
            if (config.showDateTime) {
                append(" • ")
                append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
            }
        }

        val yBase = source.height - pad
        val xPos = when (config.position) {
            Position.BOTTOM_LEFT -> pad + (if (config.showLogo) textSizeMain * 1.4f else 0f)
            Position.BOTTOM_RIGHT -> source.width - pad - paint.measureText(topLine)
            Position.BOTTOM_CENTER -> (source.width - paint.measureText(topLine)) / 2f
        }

        if (config.showLogo && config.position == Position.BOTTOM_LEFT) {
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E60012")
            }
            canvas.drawCircle(pad + textSizeMain * 0.45f, yBase - textSizeMain * 0.9f, textSizeMain * 0.45f, dotPaint)
        }

        if (topLine.isNotEmpty()) {
            canvas.drawText(topLine, xPos, yBase - textSizeMain * 1.05f, paint)
        }
        if (bottomLine.isNotEmpty()) {
            canvas.drawText(bottomLine, xPos, yBase, subPaint)
        }
        return out
    }
}
