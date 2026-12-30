package com.mochyy.mochymusic.smart

import ai.onnxruntime.*
import android.content.Context
import org.json.JSONObject
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Byte-level BPE for the matching RoBERTa vocabulary. Never mix two encoder revisions. */
internal class ClapTokenizer(context: Context) {
    private val vocab = JSONObject(Weight.Tokens.file(context).readText())
    private val ranks = Weight.Merges.file(context).readLines().drop(1).withIndex().associate { it.value to it.index }
    private val codes = Array(256) { "" }
    private val pattern = Regex("""'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)|\s+""")
    init {
        var extra = 256
        for (b in codes.indices) codes[b] = (if (b in 33..126 || b in 161..172 || b in 174..255) b else extra++).toChar().toString()
    }

    fun encode(text: String): LongArray {
        val ids = mutableListOf(0L)
        for (word in pattern.findAll(text.trim().take(256))) {
            val tokens = word.value.toByteArray().map { codes[it.toInt() and 255] }.toMutableList()
            while (tokens.size > 1) {
                var best = Int.MAX_VALUE
                var match = -1
                for (i in 0 until tokens.lastIndex) {
                    val score = ranks[tokens[i]+" "+tokens[i+1]] ?: continue
                    if (score < best) { match = i; best = score }
                }
                if (match == -1) break
                val first = tokens[match]
                val second = tokens[match+1]
                var i = 0
                while (i < tokens.lastIndex) {
                    if (tokens[i] == first && tokens[i+1] == second) {
                        tokens[i] = first+second; tokens.removeAt(i+1)
                    }
                    i++
                }
            }
            ids.addAll(tokens.map { vocab.optLong(it,3L) })
        }
        return (ids.take(76) + 2L).toLongArray()
    }
}

internal object ClapEncoder {
    private fun run(model: OrtSession, inputs: Map<String,OnnxTensor>, output: String): FloatArray {
        try {
            model.run(inputs).use { results ->
                val value = if (output in model.outputNames) results.get(output).get() else results[0]
                val vector = (value as OnnxTensor).floatBuffer
                require(vector.remaining() == 512)
                return normalized(FloatArray(512).also { vector.get(it) })
            }
        } finally { inputs.values.forEach { it.close() } }
    }

    fun text(c: Context, session: OrtSession, phrase: String, tokenizer: ClapTokenizer = ClapTokenizer(c)): FloatArray {
        val ids = tokenizer.encode(phrase)
        val inputs = session.inputNames.associateWith { name ->
            val data = when (name) {
                "input_ids" -> ids
                "attention_mask" -> LongArray(ids.size) { 1L }
                "position_ids" -> LongArray(ids.size) { it+2L }
                "token_type_ids" -> LongArray(ids.size)
                else -> error("Unknown text input")
            }
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),LongBuffer.wrap(data),longArrayOf(1,ids.size.toLong()))
        }
        return run(session, inputs, "text_embeds")
    }

    fun audio(session: OrtSession, samples: FloatArray): FloatArray {
        val mel = melFeatures(samples)
        val env = OrtEnvironment.getEnvironment()
        val inputs = session.inputNames.associateWith { name ->
            when (name) {
                "input_features" -> OnnxTensor.createTensor(env,FloatBuffer.wrap(mel), longArrayOf(1,1,1001,64))
                "is_longer" -> OnnxTensor.createTensor(env,arrayOf(booleanArrayOf(false)))
                else -> error("Unknown audio input")
            }
        }
        return run(session,inputs,"audio_embeds")
    }
}
