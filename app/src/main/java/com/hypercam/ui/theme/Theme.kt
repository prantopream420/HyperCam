package com.hypercam.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val HyperCamColorScheme = darkColorScheme(
    primary = LeicaRed,
    onPrimary = ShutterWhite,
    secondary = LeicaAmber,
    onSecondary = HyperCamBlack,
    background = HyperCamBlack,
    onBackground = TextPrimary,
    surface = HyperCamSurface,
    onSurface = TextPrimary,
    surfaceVariant = HyperCamSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    error = ShutterRecordRed,
    onError = ShutterWhite
)

private val HyperCamShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun HyperCamTheme(
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = HyperCamColorScheme,
        typography = HyperCamTypography,
        shapes = HyperCamShapes,
        content = content
    )
}
