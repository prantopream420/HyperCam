package com.hypercam.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.camera.CameraMode
import com.hypercam.ui.theme.LeicaRed
import com.hypercam.ui.theme.ModeSelected
import com.hypercam.ui.theme.ModeUnselected
import kotlinx.coroutines.launch

/**
 * HyperOS 4 swipeable camera mode carousel with Leica red indicator dot.
 */
@Composable
fun ModeCarousel(
    currentMode: CameraMode,
    supports50Mp: Boolean = true,
    onModeChanged: (CameraMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val modes = remember(supports50Mp) {
        buildList {
            add(CameraMode.PRO to "PRO")
            add(CameraMode.PHOTO to "PHOTO")
            add(CameraMode.PORTRAIT to "PORTRAIT")
            add(CameraMode.VIDEO to "VIDEO")
            add(CameraMode.NIGHT to "NIGHT")
            if (supports50Mp) {
                add(CameraMode.HIGHRES_50MP to "50MP")
            }
        }
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(currentMode) {
        val idx = modes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
        listState.animateScrollToItem(idx)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        contentAlignment = Alignment.Center
    ) {
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 132.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(modes) { index, (mode, label) ->
                val isSelected = mode == currentMode
                val color by animateColorAsState(
                    targetValue = if (isSelected) ModeSelected else ModeUnselected,
                    animationSpec = tween(200),
                    label = "modeColor"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isSelected) 1.08f else 0.94f,
                    animationSpec = tween(200),
                    label = "modeScale"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .scale(scale)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onModeChanged(mode)
                            coroutineScope.launch {
                                listState.animateScrollToItem(index)
                            }
                        }
                        .padding(vertical = 4.dp, horizontal = 4.dp)
                ) {
                    Text(
                        text = label,
                        color = color,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) LeicaRed else androidx.compose.ui.graphics.Color.Transparent)
                    )
                }
            }
        }
    }
}
