package com.mochyy.mochymusic.playback

import com.mochyy.mochymusic.constants.AudioQuality
import com.mochyy.mochymusic.db.entities.FormatEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mochyy.mochymusic.eq.audio.StereoPeakGuard
import com.mochyy.mochymusic.module.catalog.BackendAudioStream

class StreamCacheQualityTest {
    @Test
    fun highOnlyRetriesAtStartAndOnlyAcceptsARealUpgrade() {
        val low = BackendAudioStream("initial", itag = 250, bitrate = 64000, sampleRate = 48000, durationSec = 180)
        val good = low.copy(streamUrl = "alternative", itag = 140, bitrate = 128000, sampleRate = 44100)
        assertTrue(StreamCacheQuality.shouldRetry(low, AudioQuality.HIGH, 0L))
        assertFalse(StreamCacheQuality.shouldRetry(low, AudioQuality.LOW, 0L))
        assertFalse(StreamCacheQuality.shouldRetry(low, AudioQuality.HIGH, 1L))
        assertFalse(StreamCacheQuality.shouldRetry(low.copy(fromStudio = true), AudioQuality.HIGH, 0L))
        assertFalse(StreamCacheQuality.shouldRetry(good, AudioQuality.HIGH, 0L))
        assertTrue(StreamCacheQuality.improves(low, good))
        assertFalse(StreamCacheQuality.improves(low, good.copy(durationSec = 175)))
        assertFalse(StreamCacheQuality.improves(low, good.copy(bitrate = 0)))
        assertFalse(StreamCacheQuality.improves(low, good.copy(sampleRate = 22050)))
        assertFalse(StreamCacheQuality.improves(low, good.copy(mimeType = "video/mp4")))
        assertFalse(StreamCacheQuality.improves(low, good.copy(fromMusicVideo = true)))
    }

    @Test
    fun boostedPeaksStayBoundedAndGainRecoversWithoutPumping() {
        val guard = StereoPeakGuard()
        for (rate in listOf(44100, 48000, 96000)) {
            guard.reset(rate)
            assertEquals(1f, guard.scale(0.8f), 0f)
            val caught = guard.scale(2f)
            assertEquals(StereoPeakGuard.CEILING, 2f * caught, 0.000001f)
            repeat(rate / 40) { assertEquals(caught, guard.scale(0f), 0f) }
            assertTrue(guard.scale(0f) > caught)
            repeat(rate * 2) { guard.scale(0f) }
            assertTrue(guard.resting)
            repeat(rate) { n ->
                val peak = (n % 501) / 100f
                assertTrue(peak * guard.scale(peak) <= StereoPeakGuard.CEILING + 0.000001f)
            }
        }
    }


    private fun format(itag: Int, bitrate: Int, sampleRate: Int? = 48_000, mime: String = "audio/webm") = FormatEntity(
        id = "vid1",
        itag = itag,
        mimeType = mime,
        codecs = if (mime == "audio/webm") "opus" else "mp4a.40.2",
        bitrate = bitrate,
        sampleRate = sampleRate,
        contentLength = 3_000_000L,
        loudnessDb = -6.0,
        playbackUrl = null,
    )

    @Test
    fun `auto requests high on every network and manual tiers survive`() {
        for (quality in AudioQuality.entries) {
            val requested = if (quality == AudioQuality.AUTO) AudioQuality.HIGH else quality
            assertEquals(requested, StreamCacheQuality.effectiveTier(quality, dataSaverActive = false))
            assertEquals(AudioQuality.LOW, StreamCacheQuality.effectiveTier(quality, dataSaverActive = true))
        }
    }

    @Test
    fun `high retries compressed fallbacks on replay without blocking offline use`() {
        val fallback = format(251, 110_000)
        assertTrue(StreamCacheQuality.isAcceptableForTier(fallback, AudioQuality.MEDIUM, false))
        assertFalse(StreamCacheQuality.isAcceptableForTier(fallback, AudioQuality.HIGH, false))
        assertTrue(StreamCacheQuality.isAcceptableForTier(fallback, AudioQuality.HIGH, true))
        assertFalse(StreamCacheQuality.reusable(251, 119_999, 48_000, AudioQuality.HIGH))
        assertTrue(StreamCacheQuality.reusable(251, 120_000, 48_000, AudioQuality.HIGH))
        assertFalse(StreamCacheQuality.reusable(140, 128_000, 22_050, AudioQuality.HIGH))
        assertTrue(StreamCacheQuality.reusable(0, 0, null, AudioQuality.HIGH))
        assertTrue(StreamCacheQuality.isAcceptableForTier(null, AudioQuality.HIGH, false))
    }

    @Test
    fun `rejects cached 64 kbps and itag 18 fallback when online on MEDIUM or HIGH`() {
        val opus64 = format(itag = 250, bitrate = 70_000)
        val heAac48 = format(itag = 139, bitrate = 50_000, sampleRate = 22_050, mime = "audio/mp4")
        val prog18 = format(itag = 18, bitrate = 108_000, sampleRate = 22_050, mime = "video/mp4")

        assertFalse(StreamCacheQuality.isAcceptableForTier(opus64, AudioQuality.MEDIUM, offline = false))
        assertFalse(StreamCacheQuality.isAcceptableForTier(opus64, AudioQuality.HIGH, offline = false))
        assertFalse(StreamCacheQuality.isAcceptableForTier(heAac48, AudioQuality.MEDIUM, offline = false))
        assertFalse(StreamCacheQuality.isAcceptableForTier(prog18, AudioQuality.HIGH, offline = false))
        assertFalse(StreamCacheQuality.isAcceptableForTier(prog18, AudioQuality.LOW, offline = false))

        // LOW accepts 64k Opus, and offline mode always allows any cached file
        assertTrue(StreamCacheQuality.isAcceptableForTier(opus64, AudioQuality.LOW, offline = false))
        assertTrue(StreamCacheQuality.isAcceptableForTier(opus64, AudioQuality.HIGH, offline = true))
        assertTrue(StreamCacheQuality.isAcceptableForTier(prog18, AudioQuality.HIGH, offline = true))
    }

    @Test
    fun `accepts 128k AAC and 160k Opus and 256k Premium cached streams`() {
        val aac128 = format(itag = 140, bitrate = 130_500, sampleRate = 44_100, mime = "audio/mp4")
        val opus160 = format(itag = 251, bitrate = 145_000, sampleRate = 48_000, mime = "audio/webm")
        val prem256 = format(itag = 774, bitrate = 256_000, sampleRate = 48_000, mime = "audio/webm")

        assertTrue(StreamCacheQuality.isAcceptableForTier(aac128, AudioQuality.MEDIUM, offline = false))
        assertTrue(StreamCacheQuality.isAcceptableForTier(aac128, AudioQuality.HIGH, offline = false))
        assertTrue(StreamCacheQuality.isAcceptableForTier(opus160, AudioQuality.HIGH, offline = false))
        assertTrue(StreamCacheQuality.isAcceptableForTier(prem256, AudioQuality.HIGH, offline = false))
    }
}
