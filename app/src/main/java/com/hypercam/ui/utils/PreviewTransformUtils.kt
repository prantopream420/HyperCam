package com.hypercam.ui.utils

import android.graphics.Matrix
import android.util.Size
import android.view.TextureView

/**
 * Applies a center-crop aspect-preserving [Matrix] to [textureView] so the
 * Camera2 preview stream never stretches or squishes inside any container ratio,
 * including during TEMPLATE_RECORD video sessions.
 *
 * [TextureView] automatically rotates the [android.graphics.SurfaceTexture] buffer
 * according to the sensor orientation and scales it to fill `(viewWidth, viewHeight)`.
 * To undo that implicit non-uniform stretch and perform a uniform center-crop:
 * 1. Compute the buffer's oriented aspect ratio in portrait display space.
 * 2. Compare against the container's aspect ratio and scale only the overflowing axis.
 */
fun applyPreviewTransform(
    textureView: TextureView,
    previewSize: Size,
    sensorOrientation: Int = 90
) {
    val viewWidth = textureView.width
    val viewHeight = textureView.height
    if (viewWidth <= 0 || viewHeight <= 0 || previewSize.width <= 0 || previewSize.height <= 0) {
        return
    }

    val isRotated90Or270 = (sensorOrientation == 90 || sensorOrientation == 270)
    val naturalWidth = if (isRotated90Or270) previewSize.height.toFloat() else previewSize.width.toFloat()
    val naturalHeight = if (isRotated90Or270) previewSize.width.toFloat() else previewSize.height.toFloat()

    val naturalRatio = naturalWidth / naturalHeight
    val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()

    val scaleX: Float
    val scaleY: Float
    if (viewRatio > naturalRatio) {
        scaleX = 1f
        scaleY = viewRatio / naturalRatio
    } else {
        scaleX = naturalRatio / viewRatio
        scaleY = 1f
    }

    val matrix = Matrix().apply {
        setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    }
    textureView.setTransform(matrix)
}
