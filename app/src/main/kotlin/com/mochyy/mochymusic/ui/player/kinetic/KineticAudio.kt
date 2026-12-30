package com.mochyy.mochymusic.ui.player.kinetic

import com.mochyy.mochymusic.eq.audio.AudioTap
import com.mochyy.mochymusic.eq.audio.SpectrumAnalyzer
import kotlinx.coroutines.*
import kotlin.math.*

internal class KineticAudio {
    @Volatile var kick = 0f
    @Volatile var level = 0f
    @Volatile var bpm = 0f
    // Reads only the latest PCM ring window. Nothing here runs on the decoder thread.
    suspend fun listen() = withContext(Dispatchers.Default) {
        val fft = SpectrumAnalyzer(doubleArrayOf(45.0, 70.0, 105.0, 150.0))
        val scratch = FloatArray(1024)
        var avg = .05f
        var last = 0L
        var prior = 0f
        AudioTap.listen()
        try {
            while (isActive) {
                val available = fft.update()
                val rms = if (available) AudioTap.level(scratch).coerceIn(0f,1f) else 0f
                val bass = if (available) 10f.pow(fft.levels.maxOrNull()!!.coerceIn(-90f,0f) / 20f) else 0f
                val now = System.nanoTime() / 1_000_000L
                val transient = bass > .025f && bass > avg * 1.28f && bass > prior * 1.035f && now - last > 220
                if (transient) {
                    val interval = now - last
                    if (interval in 300..970) bpm = if (bpm <= 0) 60000f / interval else bpm * .78f + 13200f / interval
                    kick = ((bass - avg) / (avg + .04f)).coerceIn(.25f, 1f)
                    last = now
                } else kick *= if (bpm > 140f) .77f else .84f
                prior = bass
                avg += (bass - avg) * .055f
                level += ((sqrt(rms) * 1.65f).coerceIn(0f,1f) - level) * .27f
                delay(22)
            }
        } finally {
            AudioTap.stopListening()
            kick = 0f; level = 0f; bpm = 0f
        }
    }
}
