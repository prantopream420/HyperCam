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

/**
 * HyperOS 4 pill-shaped zoom selector (1x, 2x, 5x) with expandable fine slider.
 */
@Composable
fun ZoomControl(
    zoomLevel: Float,
    minZoom: Float = 1.0f,
    maxZoom: Float,
    onZoomChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var showFineSlider by remember { mutableStateOf(false) }

    val presets = remember(minZoom, maxZoom) {
        buildList {
            if (minZoom <= 0.65f) add(0.5f)
            add(1.0f)
            if (maxZoom >= 2.0f) add(2.0f)
            if (maxZoom >= 5.0f) add(5.0f)
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(visible = showFineSlider && maxZoom > minZoom) {
            Slider(
                value = zoomLevel.coerceIn(minZoom, maxZoom.coerceAtLeast(minZoom + 0.1f)),
                onValueChange = onZoomChanged,
                valueRange = minZoom..maxZoom.coerceAtLeast(minZoom + 0.1f),
                colors = SliderDefaults.colors(
                    thumbColor = LeicaAmber,
                    activeTrackColor = LeicaAmber,
                    inactiveTrackColor = HyperCamSurfaceVariant
                ),
                modifier = Modifier
                    .width(220.dp)
                    .padding(bottom = 6.dp)
            )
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
                                onZoomChanged(preset.coerceIn(minZoom, maxZoom))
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
