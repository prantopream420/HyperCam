package com.hypercam.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.processing.ImageProcessor
import com.hypercam.ui.theme.LeicaAmber
import com.hypercam.ui.theme.LeicaRed
import com.hypercam.ui.theme.OverlayDark
import com.hypercam.ui.theme.TextPrimary
import com.hypercam.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/**
 * Compose "Looks" selector carousel with snap-fling LazyRow,
 * animated scale/highlight, and AnimatedContent active-look header.
 */
@Composable
fun FilterSelector(
    selectedFilter: ImageProcessor.LeicaLook,
    onFilterSelected: (ImageProcessor.LeicaLook) -> Unit,
    modifier: Modifier = Modifier
) {
    val looks = ImageProcessor.LeicaLook.entries
    val listState = rememberLazyListState()
    val snapFling = rememberSnapFlingBehavior(lazyListState = listState)
    val scope = rememberCoroutineScope()

    LaunchedEffect(selectedFilter) {
        val idx = looks.indexOf(selectedFilter).coerceAtLeast(0)
        listState.animateScrollToItem(idx)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OverlayDark)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedContent(
            targetState = selectedFilter,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
            label = "activeLookHeader"
        ) { look ->
            Text(
                text = "LOOK · ${look.displayName.uppercase()}",
                color = LeicaAmber,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.1.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        LazyRow(
            state = listState,
            flingBehavior = snapFling,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(looks) { index, look ->
                val selected = look == selectedFilter
                val scale by animateFloatAsState(
                    targetValue = if (selected) 1.14f else 0.90f,
                    animationSpec = tween(220),
                    label = "lookScale"
                )
                val borderColor by animateColorAsState(
                    targetValue = if (selected) LeicaRed else Color.White.copy(alpha = 0.35f),
                    animationSpec = tween(220),
                    label = "lookBorder"
                )
                val borderWidth by animateDpAsState(
                    targetValue = if (selected) 2.5.dp else 1.dp,
                    animationSpec = tween(220),
                    label = "lookBorderWidth"
                )
                val labelColor by animateColorAsState(
                    targetValue = if (selected) TextPrimary else TextSecondary,
                    animationSpec = tween(200),
                    label = "lookLabelColor"
                )

                val swatchColors = when (look) {
                    ImageProcessor.LeicaLook.NATURAL -> listOf(Color(0xFF4E6B5C), Color(0xFFD6B792))
                    ImageProcessor.LeicaLook.VIVID -> listOf(Color(0xFF1E88E5), Color(0xFFFF7043))
                    ImageProcessor.LeicaLook.LEICA_CLASSIC -> listOf(Color(0xFF3E352F), Color(0xFFC29B61))
                    ImageProcessor.LeicaLook.LEICA_MONOCHROM -> listOf(Color(0xFF181818), Color(0xFFDCDCDC))
                    ImageProcessor.LeicaLook.LEICA_CHROME -> listOf(Color(0xFF2B4C59), Color(0xFFE0A96D))
                    ImageProcessor.LeicaLook.LEICA_WARM -> listOf(Color(0xFF8D4E2A), Color(0xFFFFCA7A))
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .scale(scale)
                        .clickable {
                            onFilterSelected(look)
                            scope.launch { listState.animateScrollToItem(index) }
                        }
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(swatchColors))
                            .border(width = borderWidth, color = borderColor, shape = CircleShape)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = look.displayName,
                        color = labelColor,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
