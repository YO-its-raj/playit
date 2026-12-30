import com.mochyy.mochymusic.playback.VideoLink
import com.mochyy.mochymusic.ui.player.kinetic.*
import com.mochyy.mochymusic.smart.*
import kotlin.math.*

fun main() {
    val id = "dQw4w9WgXcQ"
    for (link in listOf("https://youtu.be/$id", "https://www.youtube.com/watch?v=$id",
        "https://youtube.com/shorts/$id", "https://music.youtube.com/watch?v=$id",
        "https://m.youtube.com/live/$id", "https://www.youtube.com/embed/$id")) {
        check(VideoLink.parse("Watch this $link") == VideoLink(id,0))
    }
    check(VideoLink.parse("https://music.youtube.com/watch?v=$id&list=radio&t=67") == VideoLink(id,67000))
    check(VideoLink.parse("youtu.be/$id?t=2m14s")?.startMs == 134000L)
    check(VideoLink.parse("https://youtube.com.attacker.invalid/watch?v=$id") == null)
    check(VideoLink.parse("https://youtu.be/short") == null)
    check(VideoLink.parse("https://youtube.com@notyoutube.example/watch?v=$id") == null)
    val clock = CueClock(listOf(Cue(200,"a"),Cue(1400,"b"),Cue(1700,"c")))
    check(clock.index(199) == -1 && clock.index(200) == 0 && clock.index(1700) == 2)
    check(clock.index(1420) == 1 && clock.index(1100) == 0)
    check((0..4).map { clock.layout(TypeMode.Auto,it) }.toSet().size == 5)
    val camera = Camera()
    repeat(60) { camera.update(Lens.Follow, .5f,.5f,0L,1f,1f/60f,false) }
    check(abs(camera.zoom.value-1.065f)<.002f)
    camera.update(Lens.Off,1f,1f,0L,1f,.01f,false)
    check(camera.zoom.value == 1f && camera.x.value == 0f && camera.tilt.value == 0f)
    val wave = FloatArray(4096) { sin(2*PI*20*it/4096).toFloat() }
    val fft = Spectral(wave.size)
    wave.copyInto(fft.re)
    fft.transform()
    check(abs(fft.im[20]+2048f) < .01f)
    fft.transform(true)
    check(wave.indices.all { abs(wave[it]-fft.re[it]) < .00002f })
    val features = melFeatures(wave)
    check(features.size == 64064 && features.all { it.isFinite() })
    val vector = normalized(FloatArray(512) { it.toFloat() })
    check(abs(vector.sumOf { it.toDouble()*it } - 1) < .0001)
    check(runCatching { normalized(FloatArray(512)) }.isFailure)
    println("URLs, seeks, timing, camera, layout rotation, FFT round trip, mel and vector checks passed.")
}
