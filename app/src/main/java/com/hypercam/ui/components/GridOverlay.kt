package com.hypercam.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.hypercam.camera.GridType
import com.hypercam.ui.theme.GridLineColor

/**
 * Viewfinder composition grid overlay (Rule of Thirds, Golden Ratio, Crosshair).
 */
@Composable
fun GridOverlay(
    gridType: GridType,
    modifier: Modifier = Modifier
) {
    if (gridType == GridType.NONE) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val stroke = 1.dp.toPx()

        when (gridType) {
            GridType.RULE_OF_THIRDS -> {
                for (i in 1..2) {
                    val x = w * i / 3f
                    val y = h * i / 3f
                    drawLine(GridLineColor, Offset(x, 0f), Offset(x, h), stroke)
                    drawLine(GridLineColor, Offset(0f, y), Offset(w, y), stroke)
                }
            }

            GridType.GOLDEN_RATIO -> {
                val phi = 0.381966f
                val invPhi = 1f - phi
                drawLine(GridLineColor, Offset(w * phi, 0f), Offset(w * phi, h), stroke)
                drawLine(GridLineColor, Offset(w * invPhi, 0f), Offset(w * invPhi, h), stroke)
                drawLine(GridLineColor, Offset(0f, h * phi), Offset(w, h * phi), stroke)
                drawLine(GridLineColor, Offset(0f, h * invPhi), Offset(w, h * invPhi), stroke)
            }

            GridType.CROSSHAIR -> {
                val cx = w / 2f
                val cy = h / 2f
                val len = 20.dp.toPx()
                drawLine(GridLineColor, Offset(cx - len, cy), Offset(cx + len, cy), stroke * 1.5f)
                drawLine(GridLineColor, Offset(cx, cy - len), Offset(cx, cy + len), stroke * 1.5f)
            }

            GridType.NONE -> Unit
        }
    }
}
