package com.hypercam.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypercam.processing.ImageProcessor
import com.hypercam.ui.theme.LeicaRed
import com.hypercam.ui.theme.OverlayDark
import com.hypercam.ui.theme.TextPrimary
import com.hypercam.ui.theme.TextSecondary

/**
 * Leica-inspired color look selector strip.
 */
@Composable
fun FilterSelector(
    selectedFilter: ImageProcessor.LeicaLook,
    onFilterSelected: (ImageProcessor.LeicaLook) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .background(OverlayDark)
            .padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(ImageProcessor.LeicaLook.entries) { look ->
            val selected = look == selectedFilter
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
                modifier = Modifier.clickable { onFilterSelected(look) }
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(swatchColors))
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) LeicaRed else Color.White.copy(alpha = 0.35f),
                            shape = CircleShape
                        )
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = look.displayName,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}
