package com.mochyy.mochymusic.eq.audio

import kotlin.math.exp

/** Sample-peak control for the boosted path. One gain per frame preserves stereo balance.
 * Holding gain over bass cycles avoids repeatedly releasing and catching adjacent peaks.
 * There is no extra buffer delay. Unprocessed tracks bypass the entire stage.
 */
internal class StereoPeakGuard {
    private var holdFrames = 0
    private var remaining = 0
    private var recovery = 0f
    private var gain = 1f
    val resting get() = gain == 1f

    fun reset(sampleRate: Int) {
        holdFrames = (sampleRate / 40).coerceAtLeast(1)
        recovery = 1f - exp(-1f / (0.12f * sampleRate.coerceAtLeast(1)))
        gain = 1f
        remaining = 0
    }

    fun scale(peak: Float): Float {
        if (!peak.isFinite()) return 0f
        val target = if (peak > CEILING) CEILING / peak else 1f
        if (target < gain) {
            gain = target
            remaining = holdFrames
        } else if (remaining > 0) {
            remaining--
        } else if (gain < 1f) {
            gain = minOf(target, gain + (1f - gain) * recovery)
            if (target == 1f && gain > 0.9995f) gain = 1f
        }
        return gain
    }

    companion object {
        const val CEILING = 0.944f
    }
}
