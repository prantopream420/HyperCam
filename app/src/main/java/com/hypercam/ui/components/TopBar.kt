package com.hypercam.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.camera.*
import com.hypercam.ui.theme.*

/**
 * HyperOS 4 top quick-settings bar.
 */
@Composable
fun TopBar(
    flashMode: FlashMode,
    isHdrEnabled: Boolean,
    isAiEnabled: Boolean,
    timerDelay: TimerDelay,
    aspectRatio: AspectRatio,
    videoQuality: VideoQuality,
    gridType: GridType,
    isWatermarkEnabled: Boolean,
    isFocusPeakingEnabled: Boolean,
    isLogVideoEnabled: Boolean = false,
    isLogSupported: Boolean = true,
    videoProfile: VideoProfile = VideoProfile.STOCK,
    currentMode: CameraMode,
    onFlashToggle: () -> Unit,
    onHdrToggle: () -> Unit,
    onAiToggle: () -> Unit,
    onTimerCycle: () -> Unit,
    onAspectRatioCycle: () -> Unit,
    onVideoQualityCycle: () -> Unit,
    onVideoProfileCycle: () -> Unit = {},
    onGridCycle: () -> Unit,
    onWatermarkToggle: () -> Unit,
    onFocusPeakingToggle: () -> Unit,
    onLogVideoToggle: () -> Unit = {},
    onOpenSettings: () -> Unit,
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var internalExpanded by remember { mutableStateOf(false) }
    val isExpanded = if (onExpandedChange != null) expanded else internalExpanded
    val setExpanded: (Boolean) -> Unit = { v ->
        if (onExpandedChange != null) onExpandedChange(v) else internalExpanded = v
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OverlayDark)
            .windowInsetsPadding(
                WindowInsets.displayCutout.union(WindowInsets.statusBars)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Flash
            IconButton(onClick = onFlashToggle) {
                val icon = when (flashMode) {
                    FlashMode.OFF -> Icons.Rounded.FlashOff
                    FlashMode.ON -> Icons.Rounded.FlashOn
                    FlashMode.AUTO -> Icons.Rounded.FlashAuto
                    FlashMode.TORCH -> Icons.Rounded.Highlight
                }
                val tint = if (flashMode == FlashMode.OFF) TextPrimary else LeicaAmber
                Icon(imageVector = icon, contentDescription = "Flash", tint = tint)
            }

            // Photo-only HDR & AI pills
            if (currentMode != CameraMode.VIDEO) {
                TopPillButton(
                    label = "HDR",
                    active = isHdrEnabled,
                    onClick = onHdrToggle
                )

                TopPillButton(
                    label = "AI",
                    active = isAiEnabled,
                    onClick = onAiToggle
                )
            }

            // Aspect Ratio (Photo) or Video Quality + LOG (Video) Pills
            if (currentMode == CameraMode.VIDEO) {
                if (isLogSupported) {
                    TopPillButton(
                        label = "LOG",
                        active = isLogVideoEnabled,
                        onClick = onLogVideoToggle
                    )
                }
                TopPillButton(
                    label = videoQuality.label,
                    active = true,
                    onClick = onVideoQualityCycle
                )
            } else {
                val ratioLabel = when (aspectRatio) {
                    AspectRatio.RATIO_4_3 -> "4:3"
                    AspectRatio.RATIO_16_9 -> "16:9"
                    AspectRatio.RATIO_1_1 -> "1:1"
                    AspectRatio.RATIO_FULL -> "FULL"
                }
                TopPillButton(
                    label = ratioLabel,
                    active = false,
                    onClick = onAspectRatioCycle
                )
            }

            // More Menu Toggle
            IconButton(onClick = { setExpanded(!isExpanded) }) {
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.Tune,
                    contentDescription = "More Settings",
                    tint = if (isExpanded) LeicaAmber else TextPrimary
                )
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (currentMode != CameraMode.VIDEO) {
                    TopPillButton(
                        label = if (timerDelay == TimerDelay.OFF) "TIMER" else "${timerDelay.seconds}s",
                        active = timerDelay != TimerDelay.OFF,
                        onClick = onTimerCycle
                    )
                }
                TopPillButton(
                    label = when (gridType) {
                        GridType.NONE -> "GRID OFF"
                        GridType.RULE_OF_THIRDS -> "3×3"
                        GridType.GOLDEN_RATIO -> "GOLDEN"
                        GridType.CROSSHAIR -> "CROSS"
                    },
                    active = gridType != GridType.NONE,
                    onClick = onGridCycle
                )
                if (currentMode != CameraMode.VIDEO) {
                    TopPillButton(
                        label = "LEICA WM",
                        active = isWatermarkEnabled,
                        onClick = onWatermarkToggle
                    )
                }
                if (currentMode == CameraMode.PRO) {
                    TopPillButton(
                        label = "PEAK",
                        active = isFocusPeakingEnabled,
                        onClick = onFocusPeakingToggle
                    )
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopPillButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) LeicaAmber.copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (active) LeicaAmber else TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp
        )
    }
}
