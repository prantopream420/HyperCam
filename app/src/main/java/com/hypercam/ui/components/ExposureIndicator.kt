package com.hypercam.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.ui.theme.LeicaAmber
import com.hypercam.ui.theme.OverlayDark
import com.hypercam.ui.theme.TextPrimary

/**
 * Compact vertical EV meter bar displayed on the viewfinder edge when EV != 0.
 */
@Composable
fun ExposureIndicator(
    ev: Int,
    maxSteps: Int = 12,
    modifier: Modifier = Modifier
) {
    if (ev == 0) return

    val normalized = ((ev + maxSteps).toFloat() / (maxSteps * 2)).coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(targetValue = normalized, label = "evBar")

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(OverlayDark)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = String.format("%+.1f", ev / 3f),
            color = LeicaAmber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(72.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(TextPrimary.copy(alpha = 0.2f)),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(animatedFill)
                    .background(LeicaAmber)
            )
        }
    }
}
