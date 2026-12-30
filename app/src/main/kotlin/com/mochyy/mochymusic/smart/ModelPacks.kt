package com.mochyy.mochymusic.smart

import ai.onnxruntime.*
import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val clap = "https://huggingface.co/Xenova/clap-htsat-unfused/resolve/c28f2883575e590e04d3146ff0713c2448d691ba/"
internal enum class Weight(val path: String, val size: Long, val hash: String) {
    Audio(clap+"onnx/audio_model_quantized.onnx",34301667L,"3fcff2c8824e7bcb83a983f2a49edab3b60cbcf4872ac70efee517355173bd1f"),
    Text(clap+"onnx/text_model_quantized.onnx",126603263L,"1a3df8b197e249816e08415fd040434c44762b2eea7eb7bf8a48a0f0bf3c14e5"),
    Tokens(clap+"vocab.json",798293L,"ed19656ea1707df69134c4af35c8ceda2cc9860bf2c3495026153a133670ab5e"),
    Merges(clap+"merges.txt",456318L,"1ce1664773c50f3e0cc8842619a93edc4624525b728b188a9e0be33b7726adc5"),
    Vocals("https://huggingface.co/MixDirective/open-unmix-umxhq-vocals-onnx/resolve/e06097d3193a4c3168b5ddd2a479a680b1176c16/model.onnx",35623512L,"f27742bb52b24cb039614dc76d0764e279df3eb2a9d6daa82c6daee3369ec747");
    fun file(context: Context) = File(context.noBackupFilesDir, "models/$hash")
}

internal object ModelPacks {
    val vibe = listOf(Weight.Audio,Weight.Text,Weight.Tokens,Weight.Merges)
    val inference = Mutex()
    private val downloads = Mutex()
    fun capable(c: Context): Boolean {
        val manager = c.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return !manager.isLowRamDevice && !memory.lowMemory && memory.availMem > 740_000_000L
    }
    fun ready(c: Context, files: List<Weight>) = files.all { it.file(c).length() == it.size }

    suspend fun install(c: Context, files: List<Weight>, report: (Float) -> Unit) = withContext(Dispatchers.IO) {
        downloads.withLock {
            val total = files.sumOf { it.size }
            var done = 0L
            val buffer = ByteArray(128 * 1024)
            for (model in files) {
                val file = model.file(c)
                if (file.length() != model.size) {
                    file.parentFile!!.mkdirs()
                    check(file.parentFile!!.usableSpace > model.size + 64_000_000L)
                    val tmp = File(file.path + ".part")
                    try {
                        val hash = MessageDigest.getInstance("SHA-256")
                        val source = URL(model.path).openConnection().apply {
                            connectTimeout = 15000; readTimeout = 35000
                            setRequestProperty("Accept-Encoding","identity")
                        }
                        source.getInputStream().use { input ->
                            tmp.outputStream().buffered().use { output ->
                                var n = 0L
                                while (true) {
                                    ensureActive()
                                    val len = input.read(buffer)
                                    if (len < 0) break
                                    n += len
                                    check(n <= model.size)
                                    hash.update(buffer,0,len)
                                    output.write(buffer,0,len)
                                    report((done+n).toFloat()/total)
                                }
                            }
                        }
                        check(tmp.length() == model.size && hash.digest().joinToString("") { "%02x".format(it) } == model.hash)
                        check(tmp.renameTo(file))
                    } finally { tmp.delete() }
                }
                done += model.size
                report(done.toFloat()/total)
            }
        }
    }
    fun session(c: Context, weight: Weight): OrtSession {
        check(capable(c) && weight.file(c).length() == weight.size)
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            OrtEnvironment.getEnvironment().createSession(weight.file(c).absolutePath,options)
        }
    }
}
