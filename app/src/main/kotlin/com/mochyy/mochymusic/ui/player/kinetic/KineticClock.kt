package com.mochyy.mochymusic.ui.player.kinetic

import kotlin.math.*

internal enum class TypeMode { Auto, Slam, Arc, Typewriter, Echo, Split }
internal enum class Lens { Follow, Stream, Subtle, Off }
internal data class Cue(val ms: Long, val text: String, val words: List<Word> = emptyList())
internal data class Word(val at: Long, val end: Long, val start: Int, val stop: Int)

internal class CueClock(val cues: List<Cue>) {
    fun index(ms: Long): Int {
        var a = 0
        var b = cues.size
        while (a < b) {
            val mid = (a+b) ushr 1
            if (cues[mid].ms <= ms) a = mid+1 else b = mid
        }
        return a - 1
    }
    fun layout(mode: TypeMode, line: Int) =
        if (mode != TypeMode.Auto) mode else TypeMode.entries[1 + (line.coerceAtLeast(0) % 5)]
}

// Exact solution for a critically damped spring. A discontinuity resets momentum.
internal class Spring {
    var value = 0f
    private var speed = 0f
    fun step(target: Float, dt: Float, reset: Boolean): Float {
        if (reset) { value = target; speed = 0f; return target }
        val t = dt.coerceIn(0f,.09f)
        val decay = exp(-11f * t)
        val diff = value - target
        val temp = (speed + diff * 11f) * t
        value = target + (diff + temp) * decay
        speed = (speed - 11f * temp) * decay
        return value
    }
}

internal class Camera {
    val x = Spring()
    val y = Spring()
    val zoom = Spring()
    val tilt = Spring()
    fun update(lens: Lens, wordX: Float, phase: Float, position: Long, beat: Float, dt: Float, jumped: Boolean) {
        val off = lens == Lens.Off
        val pan = when (lens) {
            Lens.Follow -> -wordX * .095f
            Lens.Stream -> cos(position / 2200f) * .048f
            Lens.Subtle -> sin(position / 3600f) * .016f
            Lens.Off -> 0f
        }
        x.step(pan, dt, off || jumped)
        y.step(when (lens) {
            Lens.Follow -> -.014f * beat
            Lens.Stream -> (.5f-phase) * .13f
            Lens.Subtle -> cos(position / 2800f) * .012f
            Lens.Off -> 0f
        }, dt, off || jumped)
        zoom.step(if (off) 1f else 1f + beat * if (lens == Lens.Subtle) .016f else .065f, dt, off || jumped)
        tilt.step(pan * 35f, dt, off || jumped)
    }
}
