package com.mochyy.mochymusic.smart

import ai.onnxruntime.*
import android.content.Context
import android.net.Uri
import com.mochyy.mochymusic.models.MediaMetadata
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.nio.*
import java.security.MessageDigest
import kotlin.math.*

/** Disk-backed, stereo Open-Unmix overlap-add. Only one 3-second window is resident. */
internal object Stems {
    private const val N = 4096
    private const val hop = 1024
    private const val frames = 128
    private const val bins = 2049
    private const val edge = 8
    private const val block = (frames - edge*2) * hop
    private const val maxSamples = 44100 * 60 * 20
    data class PairFiles(val music: File, val vocals: File)
    fun pair(c: Context, song: MediaMetadata): PairFiles {
        val id = MessageDigest.getInstance("SHA-256").digest((song.id + song.localUri + song.duration).toByteArray())
            .joinToString("") { "%02x".format(it) }
        val dir = File(c.cacheDir,"playit-stems")
        return PairFiles(File(dir, id + ".backing.wav"),File(dir, id + ".voice.wav"))
    }

    private fun header(bytes: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(bytes+36); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(2); putInt(44100); putInt(176400); putShort(4); putShort(16)
        put("data".toByteArray()); putInt(bytes)
    }.array()

    suspend fun separate(ctx: Context, song: MediaMetadata, progress: (Float) -> Unit): PairFiles = withContext(Dispatchers.IO) {
        val source = Uri.parse(requireNotNull(song.localUri))
        val out = pair(ctx,song)
        ModelPacks.inference.withLock {
            if (out.music.length() > 44 && out.vocals.length() == out.music.length()) return@withLock out
            require(song.duration in 1..1200)
            val root = out.music.parentFile!!
            root.mkdirs()
            check(root.usableSpace > song.duration * 560_000L + 90_000_000)
            val pcm = File(root,"decode.tmp")
            val voice = File(root,"v.tmp")
            val bed = File(root,"b.tmp")
            try {
                pcm.outputStream().buffered(128*1024).use { stream ->
                    val frame = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    var written = 0
                    decodeLocal(ctx,source,44100,maxSamples+1) { l,r ->
                        require(++written <= maxSamples)
                        frame.putShort(0, sample(l)); frame.putShort(2,sample(r))
                        stream.write(frame.array())
                    }
                }
                val samples = (pcm.length()/4).toInt()
                ModelPacks.session(ctx,Weight.Vocals).use { model ->
                    RandomAccessFile(pcm,"r").use { input ->
                        voice.outputStream().buffered().use { vocal ->
                            bed.outputStream().buffered().use { backing ->
                                val wav = header(samples*4)
                                vocal.write(wav); backing.write(wav)
                                val worker = BlockProcessor(model)
                                for (base in 0 until samples step block) {
                                    ensureActive()
                                    while (ctx.getSystemService(android.media.AudioManager::class.java).isMusicActive) delay(500)
                                    val count = min(block,samples-base)
                                    worker.render(input,base,count,samples,vocal,backing)
                                    progress((base+count).toFloat()/samples)
                                }
                            }
                        }
                    }
                }
                check(voice.renameTo(out.vocals) && bed.renameTo(out.music))
                out
            } finally { pcm.delete(); voice.delete(); bed.delete() }
        }
    }

    private fun sample(v: Float) = (v.coerceIn(-1f,1f)*32767f).roundToInt().toShort()

    private class BlockProcessor(val model: OrtSession) {
        private val fft = Spectral(N)
        private val samples = FloatArray((frames*hop+N)*2)
        private val raw = ByteArray(samples.size*2)
        private val magnitude = FloatArray(2*bins*frames)
        private val voice = FloatArray(2*block)
        private val v = ByteBuffer.allocate(4*block).order(ByteOrder.LITTLE_ENDIAN)
        private val b = ByteBuffer.allocate(4*block).order(ByteOrder.LITTLE_ENDIAN)

        private fun spectrum(t: Int, ch: Int) {
            fft.im.fill(0f)
            for (i in 0 until N) fft.re[i] = samples[(t*hop+i)*2+ch]*fft.window[i]
            fft.transform()
        }
        fun render(file: RandomAccessFile, base: Int, length: Int, total: Int, voiceOut: OutputStream, bedOut: OutputStream) {
            val pad = edge*hop+N/2
            val start = base-pad
            val first = max(0,start)
            val last = min(total,start+samples.size/2)
            file.seek(first*4L)
            file.readFully(raw,0,4*(last-first))
            val pcm = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            for (i in samples.indices) {
                val pos = abs(start+i/2)
                val reflect = if (pos >= total) max(0,2*total-2-pos) else pos
                samples[i] = pcm.getShort(4*(reflect.coerceIn(first,last-1)-first)+2*(i%2))/32768f
            }
            for (ch in 0..1) for (t in 0 until frames) {
                spectrum(t,ch)
                for (k in 0 until bins) magnitude[(ch*bins+k)*frames+t] = hypot(fft.re[k],fft.im[k])
            }
            val estimate = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(magnitude),
                longArrayOf(1,2,bins.toLong(),frames.toLong())).use { tensor ->
                model.run(mapOf("magnitude" to tensor)).use { outputs ->
                    (outputs[0] as OnnxTensor).floatBuffer.let { src -> FloatArray(magnitude.size).also { src.get(it) } }
                }
            }
            voice.fill(0f)
            for (ch in 0..1) for (t in edge-2..frames-edge+1) {
                spectrum(t,ch)
                for (k in 0 until bins) {
                    val i = (ch*bins+k)*frames+t
                    val mask = (estimate[i]/max(1e-8f,magnitude[i])).coerceIn(0f,1f)
                    fft.re[k] *= mask; fft.im[k] *= mask
                    if (k in 1 until bins-1) { fft.re[N-k] = fft.re[k]; fft.im[N-k] = -fft.im[k] }
                }
                fft.transform(true)
                for (i in 0 until N) {
                    val dest = t*hop+i-pad
                    if (dest in 0 until length) voice[2*dest+ch] += fft.re[i]*fft.window[i]/1.5f
                }
            }
            v.clear(); b.clear()
            for (i in 0 until length*2) {
                v.putShort(sample(voice[i])); b.putShort(sample(samples[pad*2+i]-voice[i]))
            }
            voiceOut.write(v.array(),0,length*4)
            bedOut.write(b.array(),0,length*4)
        }
    }
}
