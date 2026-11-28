package com.hypercam.camera

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Perceptual multi-lens zoom interpolation and damping equations.
 *
 * Human perception of focal-length / FOV change is logarithmic rather than linear:
 * 0.5x -> 1.0x is the same 2x magnification step as 1.0x -> 2.0x or 2.5x -> 5.0x.
 * Interpolating in log-zoom space with a C2-continuous quintic smoothstep eliminates
 * acceleration jerks at start/stop and keeps perceived magnification rate uniform
 * across Ultrawide, Wide, and Telephoto lenses.
 */
object ZoomMath {

    private val defaultCrossoverPoints = floatArrayOf(1.0f, 2.0f, 5.0f)

    /**
     * C2-continuous quintic smoothstep:
     * s(u) = 6u^5 - 15u^4 + 10u^3, with s'(0)=s'(1)=0 and s''(0)=s''(1)=0.
     */
    fun quinticSmoothStep(u: Float): Float {
        val t = u.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    /**
     * Smoothly interpolates between [startZoom] and [targetZoom] in logarithmic
     * focal-length space using [quinticSmoothStep].
     *
     * z(u) = z0 * (z1 / z0)^s(u) = exp(ln(z0) + s(u) * (ln(z1) - ln(z0)))
     */
    fun interpolateLogZoom(startZoom: Float, targetZoom: Float, progress: Float): Float {
        val z0 = startZoom.coerceAtLeast(0.1f)
        val z1 = targetZoom.coerceAtLeast(0.1f)
        if (abs(z1 - z0) < 1e-4f) return z1
        val s = quinticSmoothStep(progress)
        val logZ = ln(z0) + s * (ln(z1) - ln(z0))
        return exp(logZ)
    }

    /**
     * Computes an adaptive duration (ms) for preset-to-preset lens transitions
     * proportional to the logarithmic magnification ratio |ln(z1 / z0)|.
     */
    fun transitionDurationMs(startZoom: Float, targetZoom: Float): Long {
        val z0 = startZoom.coerceAtLeast(0.1f)
        val z1 = targetZoom.coerceAtLeast(0.1f)
        val logSpan = abs(ln(z1 / z0))
        return (220f + logSpan * 85f).toLong().coerceIn(200L, 460L)
    }

    /**
     * Frame-rate-independent exponential smoothing in log-zoom space for interactive
     * pinch / slider gestures, with gentle crossover damping near physical lens
     * switch thresholds (1x, 2x, 5x) so HAL 3A/OIS handoffs stay jitter-free.
     */
    fun dampLogZoom(
        currentZoom: Float,
        targetZoom: Float,
        dtSeconds: Float,
        baseLambda: Float = 20f,
        crossoverPoints: FloatArray = defaultCrossoverPoints
    ): Float {
        val curr = currentZoom.coerceAtLeast(0.1f)
        val target = targetZoom.coerceAtLeast(0.1f)
        if (abs(target - curr) < 1e-4f) return target

        val logCurr = ln(curr)
        val logTarget = ln(target)

        // Gaussian dip in damping rate near physical lens handoff thresholds
        var crossoverAttenuation = 0f
        val sigma = 0.08f
        for (cp in crossoverPoints) {
            if (cp > 0f) {
                val dist = logCurr - ln(cp)
                crossoverAttenuation += exp(-(dist * dist) / (2f * sigma * sigma))
            }
        }
        val effectiveLambda = baseLambda * (1f - 0.35f * crossoverAttenuation.coerceIn(0f, 1f))
        val alpha = 1f - exp(-effectiveLambda * dtSeconds.coerceIn(0.001f, 0.1f))
        val nextLog = logCurr + alpha * (logTarget - logCurr)
        return exp(nextLog)
    }
}
