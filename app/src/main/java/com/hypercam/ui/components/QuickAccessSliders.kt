package com.hypercam.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.ui.theme.LeicaAmber
import com.hypercam.ui.theme.OverlayDark
import com.hypercam.ui.theme.TextPrimary
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pixel-Camera-inspired Left & Right vertical quick-access sliders on the viewfinder edges:
 * - Left edge: Exposure Compensation (EV) in [-12, 12]
 * - Right edge: Perceptual Logarithmic Zoom in [minZoom, maxZoom]
 */
@Composable
fun QuickAccessSliders(
    visible: Boolean,
    ev: Int,
    zoomLevel: Float,
    minZoom: Float,
    maxZoom: Float,
    zoomSupported: Boolean,
    onEvChanged: (Int) -> Unit,
    onZoomChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Left edge: Exposure / Brightness slider
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInHorizontally { -it },
            exit = fadeOut() + slideOutHorizontally { -it },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp)
        ) {
            val normalizedEv = ((ev + 12f) / 24f).coerceIn(0f, 1f)
            VerticalQuickSlider(
                label = "EV",
                valueText = if (ev > 0) "+$ev" else "$ev",
                normalizedValue = normalizedEv,
                accentColor = LeicaAmber,
                onValueChange = { norm ->
                    val nextEv = (-12f + norm * 24f).roundToInt().coerceIn(-12, 12)
                    if (nextEv != ev) onEvChanged(nextEv)
                }
            )
        }

        // Right edge: Perceptual Log-Zoom slider
        AnimatedVisibility(
            visible = visible && zoomSupported && maxZoom > minZoom,
            enter = fadeIn() + slideInHorizontally { it },
            exit = fadeOut() + slideOutHorizontally { it },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp)
        ) {
            val safeMin = minZoom.coerceAtLeast(0.1f)
            val safeMax = maxZoom.coerceAtLeast(safeMin + 0.1f)
            val ratio = safeMax / safeMin
            val normZoom = (ln(zoomLevel.coerceIn(safeMin, safeMax) / safeMin) / ln(ratio)).coerceIn(0f, 1f)

            VerticalQuickSlider(
                label = "ZOOM",
                valueText = String.format(Locale.US, "%.1f×", zoomLevel),
                normalizedValue = normZoom,
                accentColor = LeicaAmber,
                onValueChange = { norm ->
                    val nextZoom = (safeMin * ratio.pow(norm)).coerceIn(safeMin, safeMax)
                    onZoomChanged(nextZoom)
                }
            )
        }
    }
}

@Composable
private fun VerticalQuickSlider(
    label: String,
    valueText: String,
    normalizedValue: Float,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(OverlayDark)
            .padding(horizontal = 6.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            color = TextPrimary.copy(alpha = 0.75f),
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .width(28.dp)
                .height(140.dp)
                .pointerInput(normalizedValue) {
                    var current = normalizedValue
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        val delta = -dragAmount / size.height.toFloat()
                        current = (current + delta).coerceIn(0f, 1f)
                        onValueChange(current)
                    }
                }
        ) {
            val centerX = size.width / 2f
            val topY = 8.dp.toPx()
            val bottomY = size.height - 8.dp.toPx()
            val trackH = (bottomY - topY).coerceAtLeast(1f)
            val thumbY = bottomY - normalizedValue.coerceIn(0f, 1f) * trackH

            // Discrete tick marks
            val ticks = 9
            for (i in 0 until ticks) {
                val ty = topY + (i.toFloat() / (ticks - 1)) * trackH
                drawLine(
                    color = Color.White.copy(alpha = if (i == ticks / 2) 0.55f else 0.25f),
                    start = Offset(centerX - 5.dp.toPx(), ty),
                    end = Offset(centerX + 5.dp.toPx(), ty),
                    strokeWidth = if (i == ticks / 2) 2.dp.toPx() else 1.dp.toPx()
                )
            }

            // Active track from bottom to thumb
            drawLine(
                color = accentColor,
                start = Offset(centerX, bottomY),
                end = Offset(centerX, thumbY),
                strokeWidth = 3.dp.toPx()
            )

            // Thumb
            drawCircle(
                color = accentColor,
                radius = 6.dp.toPx(),
                center = Offset(centerX, thumbY)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = valueText,
            color = accentColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
