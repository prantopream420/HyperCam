package com.hypercam.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.ui.theme.*
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

/**
 * HyperOS 4 pill-shaped zoom selector (0.5x, 1x, 2x, 5x) with expandable
 * perceptual logarithmic slider that auto-expands during video recording.
 */
@Composable
fun ZoomControl(
    zoomLevel: Float,
    minZoom: Float = 1.0f,
    maxZoom: Float,
    isRecording: Boolean = false,
    onZoomChanged: (Float, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showFineSlider by remember { mutableStateOf(false) }
    val sliderVisible = (showFineSlider || isRecording) && maxZoom > minZoom

    val presets = remember(minZoom, maxZoom) {
        buildList {
            if (minZoom <= 0.65f) add(0.5f)
            add(1.0f)
            if (maxZoom >= 2.0f) add(2.0f)
            if (maxZoom >= 5.0f) add(5.0f)
        }
    }

    val safeMin = minZoom.coerceAtLeast(0.1f)
    val safeMax = maxZoom.coerceAtLeast(safeMin + 0.1f)
    val ratio = safeMax / safeMin
    val clampedZoom = zoomLevel.coerceIn(safeMin, safeMax)
    val normalizedSlider = (ln(clampedZoom / safeMin) / ln(ratio)).coerceIn(0f, 1f)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(visible = sliderVisible) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(OverlayDark)
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "%.1f×", clampedZoom),
                    color = LeicaAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(38.dp)
                )
                Slider(
                    value = normalizedSlider,
                    onValueChange = { t ->
                        val newZoom = safeMin * ratio.pow(t)
                        onZoomChanged(newZoom.coerceIn(safeMin, safeMax), false)
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = LeicaAmber,
                        activeTrackColor = LeicaAmber,
                        inactiveTrackColor = HyperCamSurfaceVariant
                    ),
                    modifier = Modifier.width(190.dp)
                )
            }
        }

        if (sliderVisible) {
            Spacer(modifier = Modifier.height(6.dp))
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(OverlayDark)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            presets.forEach { preset ->
                val isSelected = when {
                    preset < 1.0f -> zoomLevel < 0.85f
                    preset == 1.0f -> zoomLevel >= 0.85f && zoomLevel < 1.6f
                    preset == presets.last() -> zoomLevel >= preset - 0.3f
                    else -> kotlin.math.abs(zoomLevel - preset) < 0.4f
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) HyperCamSurfaceVariant
                            else androidx.compose.ui.graphics.Color.Transparent
                        )
                        .clickable {
                            if (isSelected) {
                                showFineSlider = !showFineSlider
                            } else {
                                onZoomChanged(preset.coerceIn(minZoom, maxZoom), true)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val label = when {
                        isSelected && kotlin.math.abs(zoomLevel - preset) >= 0.08f ->
                            String.format(Locale.US, "%.1f×", zoomLevel)
                        preset < 1.0f -> ".5×"
                        else -> "${preset.toInt()}×"
                    }
                    Text(
                        text = label,
                        color = if (isSelected) LeicaAmber else TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
