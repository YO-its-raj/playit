package com.mochyy.mochymusic.smart

import android.content.*
import android.database.sqlite.*
import android.media.AudioManager
import android.net.Uri
import androidx.work.*
import com.mochyy.mochymusic.App
import com.mochyy.mochymusic.crossmix.StreamingTrackAnalyzer
import com.mochyy.mochymusic.db.entities.Song
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.nio.*
import java.util.concurrent.TimeUnit
import kotlin.math.*

internal data class AudioRow(val signature: String, val bpm: Int, val energy: Float, val vocal: Float, val tags: String, val vector: FloatArray?)
internal fun signature(song: Song) = listOf(song.song.dateModified,song.song.localUri,song.song.duration,song.title,song.song.genre,Weight.Audio.hash,Weight.Text.hash).joinToString("|")

/** An independent rebuildable index. No library migrations or vector extensions required. */
internal class VibeIndex private constructor(c: Context) : SQLiteOpenHelper(c,"playit-vibes-1.db",null,1) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        "CREATE TABLE features(id TEXT PRIMARY KEY, stamp TEXT NOT NULL, bpm INTEGER, energy REAL, vocal REAL, tags TEXT, embedding BLOB CHECK(embedding IS NULL OR length(embedding)=2048))")
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS features")
        onCreate(db)
    }
    fun put(id: String, r: AudioRow) {
        val values = ContentValues().apply {
            put("id", id); put("stamp", r.signature); put("bpm",r.bpm); put("energy",r.energy)
            put("vocal",r.vocal); put("tags",r.tags)
            r.vector?.let { v ->
                val buf = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
                buf.asFloatBuffer().put(v)
                put("embedding",buf.array())
            }
        }
        writableDatabase.insertWithOnConflict("features",null,values,SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun remove(id: String) = writableDatabase.delete("features","id=?",arrayOf(id))
    fun each(includeVector: Boolean, action: (String,AudioRow) -> Unit) {
        val vector = if (includeVector) "embedding" else "NULL"
        readableDatabase.rawQuery("SELECT id,stamp,bpm,energy,vocal,tags," + vector + " FROM features",null).use { cur ->
            while (cur.moveToNext()) {
                val v = if (cur.isNull(6)) null else FloatArray(512).also {
                    ByteBuffer.wrap(cur.getBlob(6)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
                }
                action(cur.getString(0),AudioRow(cur.getString(1),cur.getInt(2),cur.getFloat(3),cur.getFloat(4),cur.getString(5),v))
            }
        }
    }
    companion object {
        @Volatile private var instance: VibeIndex? = null
        fun get(ctx: Context) = instance ?: synchronized(this) {
            instance ?: VibeIndex(ctx.applicationContext).also { instance = it }
        }
    }
}

// Score mutually exclusive label groups with the same encoder revision as the audio.
private val genres = listOf("acoustic guitar","ambient","rock","hip hop","electronic dance","piano","classical","jazz","pop","metal")
private val moods = listOf("happy upbeat","rainy chill","romantic","sad mellow","intense energetic")
private val voices = listOf("instrumental","singing vocals")
private fun labelVectors(ctx: Context): Map<String,FloatArray> = ModelPacks.session(ctx,Weight.Text).use { model ->
    val tokenizer = ClapTokenizer(ctx)
    (genres + moods + voices).associateWith { label -> ClapEncoder.text(ctx,model,"a recording of $label music",tokenizer) }
}

internal fun similarity(a: FloatArray,b: FloatArray): Float {
    var sum = 0f
    for (i in a.indices) sum += a[i]*b[i]
    return sum
}

class VibeWorker(private val ctx: Context, args: WorkerParameters) : CoroutineWorker(ctx,args) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val audioManager = ctx.getSystemService(AudioManager::class.java)
        val index = VibeIndex.get(ctx)
        val songs = (ctx.applicationContext as App).musicDatabase.get().localSongsByCreateDateAsc().first()
            .filter { it.song.isLocal && it.song.localUri != null }.associateBy { it.id }
        val full = ModelPacks.capable(ctx) && ModelPacks.ready(ctx,ModelPacks.vibe)
        val pending = songs.toMutableMap()
        val stale = mutableListOf<String>()
        index.each(full) { id, entry ->
            val song = songs[id]
            if (song == null || entry.signature != signature(song)) stale.add(id)
            else if (!full || entry.vector != null) pending.remove(id)
        }
        stale.forEach(index::remove)
        if (pending.isEmpty()) return@withContext Result.success()
        val deadline = android.os.SystemClock.elapsedRealtime() + 420_000L
        if (audioManager.isMusicActive) return@withContext Result.retry()
        val labels = if (full) ModelPacks.inference.withLock {
            runCatching { labelVectors(ctx) }.getOrDefault(emptyMap())
        } else emptyMap()
        var encoder: ai.onnxruntime.OrtSession? = null
        try {
            for (song in pending.values) {
                ensureActive()
                if (isStopped || audioManager.isMusicActive || android.os.SystemClock.elapsedRealtime() >= deadline) return@withContext Result.retry()
                try {
                    val data = FloatArray(480000)
                    var n = 0
                    decodeLocal(ctx, Uri.parse(song.song.localUri), 48000, data.size) { l,r -> data[n++] = (l+r)/2 }
                    val mono = if (n == data.size) data else data.copyOf(n)
                    val signal = FloatArray((n*22050L/48000L).toInt()) { mono[(it*48000L/22050L).toInt()] }
                    val analyzer = StreamingTrackAnalyzer()
                    analyzer.feed(signal,signal.size)
                    val analysis = analyzer.finish(false)
                    val energy = analysis?.vibe?.energy ?: sqrt(mono.sumOf { it.toDouble()*it }/n).toFloat()
                    val vector = if (full && !audioManager.isMusicActive && ModelPacks.capable(ctx))
                        ModelPacks.inference.withLock {
                            runCatching {
                                val model = encoder ?: ModelPacks.session(ctx, Weight.Audio).also { encoder = it }
                                ClapEncoder.audio(model,mono)
                            }.getOrNull()
                        } else null
                    val vocal = analysis?.vocal?.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: -1f
                    val tags = buildList {
                        song.song.genre?.let { add(it) }
                        if (energy > .58f) add("high energy workout") else if (energy < .35f) add("late night chill focus")
                        if (vector != null && labels.isNotEmpty()) {
                            fun best(group: List<String>) = group.maxBy { similarity(vector,labels.getValue(it)) }
                            if (song.song.genre.isNullOrBlank()) add(best(genres))
                            add(best(moods))
                            add(best(voices))
                        } else {
                            if (vocal in 0f..0.18f) add("instrumental")
                            if (vocal > .45f) add("vocals")
                        }
                    }
                    index.put(song.id, AudioRow(signature(song),analysis?.bpm?.roundToInt() ?: 0,energy,vocal,tags.joinToString(" "),vector))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue } // inaccessible files remain searchable through metadata
            }
        } finally { encoder?.close() }
        Result.success()
    }
    companion object {
        fun schedule(c: Context, refresh: Boolean = false) {
            val idle = Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true)
                .setRequiresStorageNotLow(true).setRequiresBatteryNotLow(true).build()
            val work = WorkManager.getInstance(c)
            work.enqueueUniquePeriodicWork("playit.vibes.daily",ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<VibeWorker>(24,TimeUnit.HOURS).setConstraints(idle).build())
            if (refresh) work.enqueueUniqueWork("playit.vibes.refresh",ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<VibeWorker>().setConstraints(idle).build())
        }
    }
}
