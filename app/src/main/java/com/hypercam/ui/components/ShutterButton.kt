package com.hypercam.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.hypercam.camera.CameraMode
import com.hypercam.ui.theme.LeicaRed
import com.hypercam.ui.theme.ShutterRecordRed
import com.hypercam.ui.theme.ShutterWhite

/**
 * HyperOS 4 / Leica-style shutter button.
 * - Photo/Pro/Portrait/Night/50MP: White core with crisp outer ring & Leica red accent on press.
 * - Video: Red core that morphs into a rounded square when recording.
 */
@Composable
fun ShutterButton(
    mode: CameraMode,
    isRecording: Boolean,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    isProcessing: Boolean = false,
    modifier: Modifier = Modifier
) {
    var isPressed by remember { mutableStateOf(false) }

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "shutterScale"
    )

    val isVideo = mode == CameraMode.VIDEO

    val coreSizeFraction by animateFloatAsState(
        targetValue = if (isVideo && isRecording) 0.36f else 0.78f,
        animationSpec = tween(220),
        label = "coreSize"
    )

    val coreCornerFraction by animateFloatAsState(
        targetValue = if (isVideo && isRecording) 0.18f else 0.5f,
        animationSpec = tween(220),
        label = "coreCorner"
    )

    val coreColor by animateColorAsState(
        targetValue = when {
            isVideo -> ShutterRecordRed
            isPressed -> Color(0xFFE0E0E0)
            else -> ShutterWhite
        },
        animationSpec = tween(150),
        label = "coreColor"
    )

    val ringColor by animateColorAsState(
        targetValue = when {
            isVideo && isRecording -> ShutterRecordRed
            mode == CameraMode.PRO -> LeicaRed
            else -> ShutterWhite
        },
        animationSpec = tween(200),
        label = "ringColor"
    )

    // Circular processing animation: rotates a sweep arc around the shutter.
    val transition = rememberInfiniteTransition(label = "shutterProcessing")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepAngle"
    )

    Box(
        modifier = modifier
            .size(78.dp)
            .scale(pressScale)
            .pointerInput(mode, isRecording) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = { onClick() },
                    onLongPress = { onLongPress?.invoke() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(74.dp)) {
            val strokeWidth = 3.5.dp.toPx()
            val outerRadius = (size.minDimension - strokeWidth) / 2f

            // Outer ring
            drawCircle(
                color = ringColor,
                radius = outerRadius,
                style = Stroke(width = strokeWidth)
            )

            // Processing sweep arc
            if (isProcessing) {
                drawArc(
                    color = LeicaRed,
                    startAngle = sweepAngle,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(strokeWidth / 2, strokeWidth / 2),
                    size = Size(size.minDimension - strokeWidth, size.minDimension - strokeWidth),
                    style = Stroke(width = strokeWidth)
                )
            }

            // Inner shutter / record shape
            val innerSize = size.minDimension * coreSizeFraction
            val offset = (size.minDimension - innerSize) / 2f
            val cornerPx = innerSize * coreCornerFraction

            drawRoundRect(
                color = coreColor,
                topLeft = Offset(offset, offset),
                size = Size(innerSize, innerSize),
                cornerRadius = CornerRadius(cornerPx, cornerPx)
            )
        }
    }
}
