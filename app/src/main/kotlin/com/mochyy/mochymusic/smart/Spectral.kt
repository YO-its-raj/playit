package com.mochyy.mochymusic.smart

import kotlin.math.*

/** In-place radix-2 transform, scratch and window allocated once per analysis job. */
internal class Spectral(val size: Int) {
    val re = FloatArray(size)
    val im = FloatArray(size)
    val window = FloatArray(size) { (.5 - .5*cos(2*PI*it/size)).toFloat() }
    private val sine = FloatArray(size/2) { sin(2*PI*it/size).toFloat() }
    private val cosine = FloatArray(size/2) { cos(2*PI*it/size).toFloat() }
    private val reverse = IntArray(size) { Integer.reverse(it) ushr (32-Integer.numberOfTrailingZeros(size)) }
    fun transform(inverse: Boolean = false) {
        for (i in 0 until size) {
            val j = reverse[i]
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val q = im[i]; im[i] = im[j]; im[j] = q
            }
        }
        var half = 1
        while (half < size) {
            val step = size/(half*2)
            for (start in 0 until size step half*2) {
                for (j in 0 until half) {
                    val i = start+j
                    val k = i+half
                    val s = sine[j*step] * if (inverse) 1f else -1f
                    val c = cosine[j*step]
                    val r = re[k]*c-im[k]*s
                    val q = re[k]*s+im[k]*c
                    re[k] = re[i]-r; im[k] = im[i]-q
                    re[i] += r; im[i] += q
                }
            }
            half *= 2
        }
        if (inverse) for (i in re.indices) { re[i] = re[i]/size; im[i] = im[i]/size }
    }
}

internal fun normalized(vector: FloatArray): FloatArray {
    require(vector.size == 512 && vector.all { it.isFinite() })
    val norm = sqrt(vector.sumOf { it.toDouble()*it }).toFloat()
    require(norm > 1e-8f)
    for (i in vector.indices) vector[i] = vector[i]/norm
    return vector
}

internal fun melFeatures(pcm: FloatArray): FloatArray {
    require(pcm.isNotEmpty())
    val samples = 480000
    val x = FloatArray(samples) { i -> if (i < (samples/pcm.size).coerceAtLeast(1)*pcm.size) pcm[i%pcm.size] else 0f }
    val fft = Spectral(1024)
    val output = FloatArray(1001*64)
    // CLAP unfused uses 64 area-normalised Slaney mel bands, 50 Hz to 14 kHz.
    fun hz(m: Double) = if (m < 15) m*200/3 else 1000*exp((m-15)*ln(6.4)/27)
    val high = 15+ln(14.0)*27/ln(6.4)
    val edges = DoubleArray(66) { hz(.75+(high-.75)*it/65) }
    val weights = Array(64) { i ->
        val a = edges[i]; val b = edges[i+1]; val c = edges[i+2]
        FloatArray(513) { j ->
            val f = j*48000.0/1024
            (max(0.0,min((f-a)/(b-a),(c-f)/(c-b)))*2/(c-a)).toFloat()
        }
    }
    val power = FloatArray(513)
    for (frame in 0..1000) {
        for (i in 0 until 1024) {
            val j = abs(frame*480+i-512)
            fft.re[i] = x[if (j>=samples) 2*samples-j-2 else j] * fft.window[i]
        }
        fft.im.fill(0f)
        fft.transform()
        for (j in power.indices) power[j] = fft.re[j]*fft.re[j]+fft.im[j]*fft.im[j]
        for (b in weights.indices) {
            var value = 0f
            val upper = ceil(edges[b+2]*1024/48000).toInt()
            for (j in (edges[b]*1024/48000).toInt()..upper) value += weights[b][j]*power[j]
            output[frame*64+b] = 10f * log10(max(1e-10f,value))
        }
    }
    return output
}
