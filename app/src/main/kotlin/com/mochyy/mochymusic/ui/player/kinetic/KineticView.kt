package com.mochyy.mochymusic.ui.player.kinetic

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

internal class Lettering(val cue: Cue, width: Int, size: Float) {
    val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        textSize = size
        letterSpacing = -.027f
    }
    val text: StaticLayout = StaticLayout.Builder.obtain(cue.text, 0, cue.text.length, ink, width)
        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).setMaxLines(5)
        .setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0f, .98f).build()
    val lefts = FloatArray(text.lineCount) { text.getLineLeft(it) }
    val widths = FloatArray(text.lineCount) { text.getLineWidth(it) }
    val boxes = cue.words.map { word ->
        val line = text.getLineForOffset(word.start)
        val left = text.getPrimaryHorizontal(word.start)
        val right = text.getPrimaryHorizontal(word.stop)
        RectF(min(left,right), text.getLineTop(line).toFloat(), max(left,right), text.getLineBottom(line).toFloat())
    }
}

internal class KineticView(context: Context) : View(context) {
    var readPosition: () -> Long = { 0L }
    var onSeek: (Long) -> Unit = {}
    var lens = Lens.Follow
    var mode = TypeMode.Auto
    var strength = .7f
    var running = false
    var audio = KineticAudio()
    var duration = 0L
    private val palette = FloatArray(3).apply { Color.colorToHSV(Color.CYAN,this) }
    private val lit = FloatArray(3)
    var accent = Color.CYAN
        set(value) {
            if (value != field) Color.colorToHSV(value,palette)
            field = value
        }
    var titleOnly = false
    private var clock = CueClock(emptyList())
    private var rows = emptyList<Lettering>()
    private val camera = Camera()
    private var prev = -1L
    private var stamp = 0L
    private val bg = Paint()
    private var lastIndex = -1
    private var downY = 0f
    private var lineHeight = 0f

    fun bind(lines: List<Lettering>) {
        if (rows === lines) return
        rows = lines
        clock = CueClock(rows.map { it.cue })
        stamp = 0L
        prev = -1L
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (titleOnly || rows.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = event.y
            MotionEvent.ACTION_UP -> {
                if (abs(downY - event.y) < 12f * resources.displayMetrics.density) {
                    val neighbor = ((event.y - height/2f) / max(1f, lineHeight)).roundToInt().coerceIn(-1,1)
                    rows.getOrNull(lastIndex + neighbor)?.let { onSeek(it.cue.ms) }
                    performClick()
                }
            }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(canvas: Canvas) {
        if (rows.isEmpty() || width < 1 || height < 1) return
        val now = System.nanoTime()
        val ms = readPosition().coerceAtLeast(0L)
        val dt = (now - stamp) * 1e-9f
        val jumped = stamp == 0L || abs(ms - prev) > 450 || ms < prev - 60
        prev = ms; stamp = now
        val n = clock.index(ms)
        val index = n.coerceAtLeast(0)
        lastIndex = index
        val item = rows[index]
        val start = item.cue.ms
        val end = rows.getOrNull(index + 1)?.cue?.ms ?: max(duration, start + 2600L)
        val phase = ((ms - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f,1f)
        val layout = clock.layout(mode, if (titleOnly) (ms/5200L).toInt() else index)
        val age = if (titleOnly) ms % 5200 else (ms - start).coerceAtLeast(0)
        val attack = (age / 340f).coerceIn(0f,1f)
        val exit = if (titleOnly) 1f else ((end - ms) / 230f).coerceIn(0f,1f)
        val hit = (audio.kick * strength).coerceIn(0f,1f)
        val energy = (audio.level * strength).coerceIn(0f,1f)
        val current = item.cue.words.indexOfLast { it.at <= ms }
        val word = item.boxes.getOrNull(current)
        val follow = if (word != null) word.centerX()/item.text.width - .5f else phase - .5f
        camera.update(lens, follow, phase, ms, hit + energy * .3f, dt, jumped)
        val w = width.toFloat()
        val h = height.toFloat()
        val fit = min(1f, h * .43f / item.text.height.coerceAtLeast(1))
        lineHeight = max(h * .26f, item.text.height * fit * .65f + h * .11f)
        lit[0] = palette[0]
        lit[1] = (palette[1] * (.82f + .52f * energy) + hit * .18f).coerceIn(0f,1f)
        lit[2] = (.65f * palette[2] + .18f + energy * .26f + hit * .20f).coerceAtMost(1f)
        bg.color = Color.HSVToColor(lit)
        bg.alpha = ((energy * 20 + hit * 26)).toInt()
        canvas.drawRect(0f,0f,w,h,bg)
        canvas.save()
        canvas.translate(w * (.5f + camera.x.value), h * (.5f + camera.y.value))
        canvas.rotate(camera.tilt.value)
        canvas.scale(camera.zoom.value, camera.zoom.value)
        val swing = 1f - attack
        val split = if (index % 2 == 0) 1f else -1f
        val orbit = if (layout == TypeMode.Arc) (phase - .5f) * .43f - swing * .25f else 0f
        for (delta in -1..1) {
            if (delta == 0) continue
            val adjacent = rows.getOrNull(index + delta) ?: continue
            val side = when(layout) {
                TypeMode.Arc -> .33f - .365f * cos(orbit + delta * 1.03f)
                TypeMode.Split -> split * .19f
                else -> 0f
            }
            val angle = if (layout == TypeMode.Arc) -13f * (delta + orbit) else 0f
            val factor = min(.56f, h * .19f / adjacent.text.height)
            val dy = if (layout == TypeMode.Arc) sin(orbit + delta * 1.03f) / .857f else delta.toFloat()
            drawLine(canvas, adjacent, w * side, dy * lineHeight, angle, factor, if (delta == 1) 116 else 62, Color.WHITE)
        }
        if (layout == TypeMode.Echo) {
            for (i in 1..2) drawLine(canvas, item, .014f*w*i, .045f*h*i, 0f, fit, 65/i, accent)
        }
        val x = when(layout) {
            TypeMode.Split -> -split * w * .10f
            TypeMode.Arc -> (.33f - .365f * cos(orbit)) * w
            TypeMode.Slam -> w * .095f * swing
            else -> 0f
        }
        val scale = fit * when(layout) {
            TypeMode.Slam -> .86f + .14f*attack + .11f*sin(attack * PI.toFloat())
            TypeMode.Split -> .83f
            else -> .94f + .06f*attack
        }
        canvas.save()
        canvas.translate(x, if (layout == TypeMode.Arc) lineHeight * sin(orbit) / .857f else .039f*h*swing)
        canvas.rotate(if (layout == TypeMode.Arc) -13f*orbit else split * 3f*swing)
        val pulse = scale * (1f + .035f * hit)
        canvas.scale(pulse, pulse)
        canvas.translate(-item.text.width/2f, -item.text.height/2f)
        val ink = item.ink
        ink.color = Color.WHITE
        ink.alpha = if (n < 0) 115 else (255 * (.5f+.5f*attack) * (.58f+.42f*exit)).toInt().coerceIn(0,255)
        ink.setShadowLayer(4f+20f*hit+7f*energy, 0f, 2f, if (hit > .15f) accent else Color.BLACK)
        if (layout == TypeMode.Typewriter) {
            val reveal = if (titleOnly) age / 1450f else phase * 1.45f
            val progress = reveal.coerceIn(.06f,1f) * item.text.lineCount
            for (j in 0 until item.text.lineCount) {
                val left = item.lefts[j]
                val width = item.widths[j] * (progress-j).coerceIn(0f,1f)
                canvas.save()
                canvas.clipRect(left,item.text.getLineTop(j).toFloat(),left+width,item.text.getLineBottom(j).toFloat())
                item.text.draw(canvas)
                canvas.restore()
            }
        } else item.text.draw(canvas)
        if (word != null && ms <= item.cue.words[current].end && word.width() > 0) {
            canvas.save()
            canvas.clipRect(word)
            ink.color = accent
            item.text.draw(canvas)
            canvas.restore()
        }
        ink.clearShadowLayer()
        canvas.restore()
        canvas.restore()
        if (running && isShown) postInvalidateOnAnimation()
    }

    private fun drawLine(c: Canvas, row: Lettering, x: Float, y: Float, angle: Float, scale: Float, opacity: Int, tint: Int) {
        c.save()
        c.translate(x,y); c.rotate(angle); c.scale(scale,scale)
        c.translate(-row.text.width/2f,-row.text.height/2f)
        row.ink.color = tint
        row.ink.alpha = opacity
        row.text.draw(c)
        c.restore()
    }
}
