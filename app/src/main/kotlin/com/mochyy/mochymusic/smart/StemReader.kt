package com.mochyy.mochymusic.smart

import android.net.Uri
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The local WAV data source requests ranges. Both files have the same header and sample clock. */
internal class StemReader private constructor(private val pair: Stems.PairFiles, start: Long) {
    private val vocals = RandomAccessFile(pair.vocals,"r")
    private val music = RandomAccessFile(pair.music,"r")
    private val temp = ByteArray(32768)
    private val backing = ByteBuffer.allocate(temp.size).order(ByteOrder.LITTLE_ENDIAN)
    private val data = ByteBuffer.wrap(temp).order(ByteOrder.LITTLE_ENDIAN)
    private var cursor = start
    fun close() { try { vocals.close() } finally { music.close() } }
    fun read(bytes: ByteArray, offset: Int, count: Int) {
        if (count <= 0) return
        val skip = (44L-cursor).coerceIn(0L,count.toLong()).toInt()
        var index = skip
        val gains = mix
        while (index < count) {
            val pos = cursor+index
            val first = (pos % 2L).toInt()
            val n = minOf(count-index,temp.size-2)
            val end = (n+first+1) and -2
            vocals.seek(pos-first)
            vocals.readFully(temp,0,end)
            // Reads may start or end in the middle of a PCM16 sample. Recover its missing byte.
            val buf = backing.array()
            if (first != 0) { music.seek(pos-1); buf[0] = music.readByte() }
            bytes.copyInto(buf,first,offset+index,offset+index+n)
            if (end > first+n) { music.seek(pos+n); buf[end-1] = music.readByte() }
            for (i in 0 until end step 2) {
                val value = backing.getShort(i)*gains.first + data.getShort(i)*gains.second
                backing.putShort(i,value.toInt().coerceIn(-32768,32767).toShort())
            }
            buf.copyInto(bytes,offset+index,first,first+n)
            index += n
        }
        cursor += count
    }

    companion object {
        @Volatile var mix = 1f to 0f
        @Volatile var active: Stems.PairFiles? = null
        fun open(uri: Uri, position: Long): StemReader? {
            val files = active ?: return null
            if (uri.scheme != "file" || uri.path != files.music.absolutePath || !files.vocals.exists()) return null
            return StemReader(files,position)
        }
    }
}
