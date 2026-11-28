package com.hypercam.utils

import android.content.Context
import android.view.OrientationEventListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks device orientation in 90-degree steps with hysteresis so UI icons
 * and EXIF orientation stay accurate even when the activity is locked to portrait.
 */
class OrientationListener(context: Context) {

    private val _rotationDegrees = MutableStateFlow(0)
    val rotationDegrees: StateFlow<Int> = _rotationDegrees.asStateFlow()

    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            val current = _rotationDegrees.value
            val snapped = when {
                orientation >= 330 || orientation < 30 -> 0
                orientation in 60..120 -> 90
                orientation in 150..210 -> 180
                orientation in 240..300 -> 270
                else -> current
            }
            if (snapped != current) {
                _rotationDegrees.value = snapped
            }
        }
    }

    fun enable() {
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
    }

    fun disable() {
        listener.disable()
    }
}
