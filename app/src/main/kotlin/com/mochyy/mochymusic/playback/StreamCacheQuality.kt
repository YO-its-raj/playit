package com.mochyy.mochymusic.playback

import com.mochyy.mochymusic.constants.AudioQuality
import com.mochyy.mochymusic.db.entities.FormatEntity

// decides when a temporary playerCache copy is good enough for the active quality tier, so a low-bitrate mobile or emergency fallback stream never stays pinned on wi-fi
internal object StreamCacheQuality {
    // itag 18 is the emergency 360p progressive video fallback (22 kHz low-quality AAC); 139/249/250/599/600 are YouTube's <= 70 kbps low tier
    const val ProgressiveFallbackItag = 18
    private val LowQualityItags = setOf(ProgressiveFallbackItag, 139, 249, 250, 599, 600)
    private const val MinMediumBitrateBps = 100_000
    private const val MinHighBitrateBps = 120_000
    private const val MinStandardSampleRateHz = 44_100

    /** Resolve Auto once for the backend and both caches. Data Saver already knows the network. */
    fun effectiveTier(quality: AudioQuality, dataSaverActive: Boolean): AudioQuality = when {
        dataSaverActive -> AudioQuality.LOW
        quality == AudioQuality.AUTO -> AudioQuality.HIGH
        else -> quality
    }

    /** true when the cached format satisfies the active tier (or when offline, where any cached copy should still play) */
    fun isAcceptableForTier(
        format: FormatEntity?,
        wantedTier: AudioQuality,
        offline: Boolean,
    ): Boolean {
        if (offline || format == null) return true
        return reusable(format.itag, format.bitrate, format.sampleRate, wantedTier)
    }

    /** A fallback can finish playing. On the next start, ask again for the selected tier. */
    fun reusable(itag: Int, bitrate: Int, sampleRate: Int?, wantedTier: AudioQuality): Boolean {
        if (itag == ProgressiveFallbackItag) return false
        if (wantedTier == AudioQuality.LOW) return true
        if (itag in LowQualityItags) return false
        val minimum = if (wantedTier == AudioQuality.HIGH) MinHighBitrateBps else MinMediumBitrateBps
        if (bitrate in 1 until minimum) return false
        if (sampleRate != null && sampleRate in 1 until MinStandardSampleRateHz) return false
        return true
    }
}
