package com.mochyy.mochymusic.smart

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder
import kotlinx.coroutines.*

/** Decode local media into bounded stereo blocks, retaining fractional resample phase across packets. */
internal suspend fun decodeLocal(ctx: Context, uri: Uri, target: Int, limit: Int, emit: (Float,Float) -> Unit) {
    require(uri.scheme == "file" || uri.scheme == "content" || uri.scheme == null)
    val extractor = MediaExtractor()
    try {
        if (uri.scheme == null) extractor.setDataSource(uri.toString()) else extractor.setDataSource(ctx,uri,null)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(format,null,null,0)
            decoder.start()
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var floating = false
            var inputEnd = false
            var phase = 0.0
            var count = 0
            var priorL = 0f; var priorR = 0f
            var stalled = 0
            val info = MediaCodec.BufferInfo()
            while (count < limit) {
                currentCoroutineContext().ensureActive()
                if (!inputEnd) {
                    val i = decoder.dequeueInputBuffer(6000L)
                    if (i >= 0) {
                        val b = requireNotNull(decoder.getInputBuffer(i))
                        val n = extractor.readSampleData(b,0)
                        if (n < 0) {
                            decoder.queueInputBuffer(i,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnd = true
                        } else {
                            decoder.queueInputBuffer(i,0,n,extractor.sampleTime,0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info,8000L)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val out = decoder.outputFormat
                    channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val encoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) out.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    floating = encoding == AudioFormat.ENCODING_PCM_FLOAT
                    require(floating || encoding == AudioFormat.ENCODING_PCM_16BIT)
                } else if (index >= 0) {
                    stalled = 0
                    if (info.size > 0) {
                        val b = requireNotNull(decoder.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                        b.position(info.offset); b.limit(info.offset+info.size)
                        require(channels in 1..16 && rate in 4000..768000)
                        val stride = if (floating) 4 else 2
                        while (b.remaining() >= channels*stride && count < limit) {
                            val start = b.position()
                            val l = if (floating) b.float else b.short/32768f
                            val r = if (channels == 1) l else if (floating) b.float else b.short/32768f
                            b.position(start+channels*stride)
                            if (count == 0) { priorL = l; priorR = r }
                            while (phase < 1 && count < limit) {
                                emit(priorL+(l-priorL)*phase.toFloat(),priorR+(r-priorR)*phase.toFloat())
                                count++; phase += rate.toDouble()/target
                            }
                            phase -= 1
                            priorL = l; priorR = r
                        }
                    }
                    decoder.releaseOutputBuffer(index,false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else check(++stalled < 1000)
            }
            require(count > 0)
        } finally { decoder.release() }
    } finally { extractor.release() }
}
