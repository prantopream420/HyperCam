package com.hypercam.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.hypercam.camera.CameraInfo
import com.hypercam.camera.WhiteBalancePreset
import com.hypercam.ui.theme.*
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class ProCategory(val title: String) {
    ISO("ISO"),
    SHUTTER("S"),
    EV("EV"),
    WB("WB"),
    FOCUS("AF")
}

/**
 * HyperOS 4 Pro Mode manual control strip & interactive slider.
 * Maps directly to Camera2 SENSOR_SENSITIVITY, SENSOR_EXPOSURE_TIME,
 * CONTROL_AE_EXPOSURE_COMPENSATION, CONTROL_AWB_MODE, and LENS_FOCUS_DISTANCE.
 */
@Composable
fun ManualControlPanel(
    cameraInfo: CameraInfo?,
    iso: Int?,
    shutterSpeedNs: Long?,
    ev: Int,
    whiteBalance: WhiteBalancePreset,
    focusDistance: Float?,
    onIsoChanged: (Int?) -> Unit,
    onShutterChanged: (Long?) -> Unit,
    onEvChanged: (Int) -> Unit,
    onWbChanged: (WhiteBalancePreset) -> Unit,
    onFocusChanged: (Float?) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeCategory by remember { mutableStateOf<ProCategory?>(null) }

    val minIso = cameraInfo?.isoRange?.lower ?: 50
    val maxIso = (cameraInfo?.isoRange?.upper ?: 6400).coerceAtLeast(minIso + 100)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(visible = activeCategory != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(OverlayDark)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                when (activeCategory) {
                    ProCategory.ISO -> {
                        val sliderVal = ((iso ?: minIso).toFloat() - minIso) / (maxIso - minIso)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "AUTO",
                                color = if (iso == null) LeicaAmber else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { onIsoChanged(null) }
                                    .padding(end = 12.dp)
                            )
                            Slider(
                                value = sliderVal.coerceIn(0f, 1f),
                                onValueChange = { f ->
                                    val newIso = (minIso + f * (maxIso - minIso)).roundToInt()
                                    onIsoChanged(newIso)
                                },
                                colors = proSliderColors(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    ProCategory.SHUTTER -> {
                        // Logarithmic scale from 1/4000s (250_000ns) to 4s (4_000_000_000ns)
                        val minNs = 250_000.0
                        val maxNs = 4_000_000_000.0
                        val ratio = if (shutterSpeedNs != null) {
                            (kotlin.math.ln(shutterSpeedNs.toDouble() / minNs) /
                                kotlin.math.ln(maxNs / minNs)).toFloat().coerceIn(0f, 1f)
                        } else 0.35f

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "AUTO",
                                color = if (shutterSpeedNs == null) LeicaAmber else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { onShutterChanged(null) }
                                    .padding(end = 12.dp)
                            )
                            Slider(
                                value = ratio,
                                onValueChange = { f ->
                                    val ns = (minNs * (maxNs / minNs).pow(f.toDouble())).roundToLong()
                                    onShutterChanged(ns)
                                },
                                colors = proSliderColors(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    ProCategory.EV -> {
                        Slider(
                            value = ev.toFloat(),
                            onValueChange = { onEvChanged(it.roundToInt()) },
                            valueRange = -12f..12f,
                            colors = proSliderColors()
                        )
                    }

                    ProCategory.WB -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            WhiteBalancePreset.entries.forEach { preset ->
                                val selected = preset == whiteBalance
                                Text(
                                    text = preset.name.take(4),
                                    color = if (selected) LeicaAmber else TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) HyperCamSurfaceVariant else androidx.compose.ui.graphics.Color.Transparent)
                                        .clickable { onWbChanged(preset) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    ProCategory.FOCUS -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "AF",
                                color = if (focusDistance == null) LeicaAmber else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { onFocusChanged(null) }
                                    .padding(end = 12.dp)
                            )
                            Slider(
                                value = (focusDistance ?: 0f) / 10f,
                                onValueChange = { f -> onFocusChanged((f * 10f).coerceIn(0f, 10f)) },
                                colors = proSliderColors(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    null -> Unit
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Category selector row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(OverlayDark)
                .padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            ProControlItem(
                label = ProCategory.ISO.title,
                value = iso?.toString() ?: "Auto",
                selected = activeCategory == ProCategory.ISO,
                modified = iso != null,
                onClick = {
                    activeCategory = if (activeCategory == ProCategory.ISO) null else ProCategory.ISO
                }
            )
            ProControlItem(
                label = ProCategory.SHUTTER.title,
                value = formatShutter(shutterSpeedNs),
                selected = activeCategory == ProCategory.SHUTTER,
                modified = shutterSpeedNs != null,
                onClick = {
                    activeCategory = if (activeCategory == ProCategory.SHUTTER) null else ProCategory.SHUTTER
                }
            )
            ProControlItem(
                label = ProCategory.EV.title,
                value = if (ev == 0) "0.0" else String.format("%+.1f", ev / 3f),
                selected = activeCategory == ProCategory.EV,
                modified = ev != 0,
                onClick = {
                    activeCategory = if (activeCategory == ProCategory.EV) null else ProCategory.EV
                }
            )
            ProControlItem(
                label = ProCategory.WB.title,
                value = if (whiteBalance == WhiteBalancePreset.AUTO) "Auto" else "${whiteBalance.labelKelvin}K",
                selected = activeCategory == ProCategory.WB,
                modified = whiteBalance != WhiteBalancePreset.AUTO,
                onClick = {
                    activeCategory = if (activeCategory == ProCategory.WB) null else ProCategory.WB
                }
            )
            ProControlItem(
                label = ProCategory.FOCUS.title,
                value = if (focusDistance == null) "AF" else String.format("%.1f", focusDistance),
                selected = activeCategory == ProCategory.FOCUS,
                modified = focusDistance != null,
                onClick = {
                    activeCategory = if (activeCategory == ProCategory.FOCUS) null else ProCategory.FOCUS
                }
            )
        }
    }
}

@Composable
private fun ProControlItem(
    label: String,
    value: String,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 2.dp)
    ) {
        Text(
            text = value,
            color = when {
                selected || modified -> LeicaAmber
                else -> TextPrimary
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = label,
            color = if (selected) LeicaAmber else TextSecondary,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun proSliderColors() = SliderDefaults.colors(
    thumbColor = LeicaAmber,
    activeTrackColor = LeicaAmber,
    inactiveTrackColor = HyperCamSurfaceVariant
)

private fun formatShutter(ns: Long?): String {
    if (ns == null) return "Auto"
    val sec = ns / 1_000_000_000.0
    return if (sec >= 1.0) {
        String.format("%.1f\"", sec)
    } else {
        val denom = (1.0 / sec).roundToInt().coerceAtLeast(1)
        "1/$denom"
    }
}
