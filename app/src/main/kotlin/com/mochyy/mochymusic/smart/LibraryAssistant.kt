package com.mochyy.mochymusic.smart

import android.content.Context
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.models.toMediaMetadata
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import org.json.*
import java.net.*
import kotlin.math.*

internal enum class Action { CREATE_PLAYLIST, QUEUE_NEXT, FILTER_LIBRARY }
internal data class Request(val action: Action, val vibe: String, val mood: List<String>, val bpm: Int, val limit: Int)
internal data class Picks(val request: Request, val tracks: List<MediaMetadata>, val model: Boolean, val embedded: Int, val duration: Int)

internal object LibraryAssistant {
    private const val schema = """{"type":"object","additionalProperties":false,"required":["action","vibe_query","filters","limit"],"properties":{"action":{"type":"string","enum":["CREATE_PLAYLIST","QUEUE_NEXT","FILTER_LIBRARY"]},"vibe_query":{"type":"string","maxLength":200},"filters":{"type":"object","additionalProperties":false,"required":["max_bpm","mood"],"properties":{"max_bpm":{"type":"number","minimum":0,"maximum":300},"mood":{"type":"array","items":{"type":"string"},"maxItems":12}}},"limit":{"type":"integer","minimum":1,"maximum":100}}}"""

    fun parse(raw: String): Request {
        val tokener = JSONTokener(raw)
        val o = tokener.nextValue() as JSONObject
        require(tokener.nextClean() == '\u0000')
        require(o.keys().asSequence().toSet() == setOf("action","vibe_query","filters","limit"))
        val f = o.getJSONObject("filters")
        require(f.keys().asSequence().toSet() == setOf("max_bpm","mood"))
        val mood = f.getJSONArray("mood")
        val limit = o.get("limit") as Number
        val bpm = (f.get("max_bpm") as Number).toDouble()
        val query = o.get("vibe_query") as String
        require(mood.length() <= 12 && query.length <= 200 && bpm in 0.0..300.0 &&
            limit.toDouble() in 1.0..100.0 && limit.toInt().toDouble() == limit.toDouble())
        return Request(Action.valueOf(o.get("action") as String),query,List(mood.length()) {
            (mood.get(it) as String).also { word -> require(word.length <= 64) }
        },bpm.toInt(),limit.toInt())
    }

    // A user's optional local Ollama process receives the prompt only. It never sees library records.
    private fun ollama(prompt: String): Request {
        val conn = URL("http://127.0.0.1:11434/api/generate").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.connectTimeout = 1800; conn.readTimeout = 15000
            conn.instanceFollowRedirects = false; conn.doOutput = true
            conn.setRequestProperty("Content-Type","application/json")
            val input = JSONObject().put("model","qwen2.5:3b").put("stream",false)
                .put("system","Return a library search intent only. Use 0 for unspecified BPM and 30 for unspecified song count. Never return specific tracks.")
                .put("format",JSONObject(schema)).put("prompt",prompt.take(400))
            conn.outputStream.use { it.write(input.toString().toByteArray()) }
            check(conn.responseCode == 200)
            val response = conn.inputStream.bufferedReader().use { r ->
                val buffer = CharArray(16384)
                var n = 0
                while (n < buffer.size) { val count = r.read(buffer,n,buffer.size-n); if (count < 0) break; n += count }
                String(buffer,0,n)
            }
            return parse(JSONObject(response).getString("response"))
        } finally { conn.disconnect() }
    }

    private val number = Regex("""(\d{1,3})[\s-]*(min(?:ute)?s?|hours?|hrs?|songs?|tracks?|bpm)\b""")
    private val words = Regex("""[\p{L}]+""")
    private val groups = listOf("rain rainy chill lo-fi lofi acoustic study relax calm focus ambient piano instrumental",
        "workout gym high energy rock dance party running fast energetic beats",
        "slow night midnight sleep soft dream mellow late", "love romantic romance dil pyaar",
        "hindi desi bollywood", "hip hop rap")
    fun interpret(prompt: String): Request {
        val p = prompt.lowercase()
        val action = when {
            "queue" in p || "play next" in p -> Action.QUEUE_NEXT
            "make" in p || "playlist" in p || "create" in p || "mix" in p -> Action.CREATE_PLAYLIST
            else -> Action.FILTER_LIBRARY
        }
        val nums = number.findAll(p).toList()
        return Request(action,p,emptyList(),
            nums.firstOrNull { it.groupValues[2] == "bpm" }?.groupValues?.get(1)?.toInt()?.coerceIn(0,300) ?: 0,
            nums.firstOrNull { it.groupValues[2].startsWith("song") || it.groupValues[2].startsWith("track") }?.groupValues?.get(1)?.toInt()?.coerceIn(1,100) ?: 30)
    }

    suspend fun query(ctx: Context, db: MusicDatabase, input: String, seed: MediaMetadata?, llm: Boolean): Picks = withContext(Dispatchers.IO) {
        val chip = input.lowercase().takeIf { it in setOf("high energy","late night","instrumental","focus","vocals") }
        val ai = if (llm && seed == null && chip == null) runCatching { ollama(input) }.getOrNull() else null
        val req = ai ?: interpret(input)
        val seconds = number.findAll(input.lowercase()).sumOf {
            val n = it.groupValues[1].toInt()
            when (it.groupValues[2].first()) { 'm' -> n*60; 'h' -> n*3600; else -> 0 }
        }
        val terms = words.findAll((req.vibe + " " + req.mood.joinToString(" ")).lowercase()).map { it.value }
            .filter { it.length >= 3 && it !in setOf("make","from","library","song","songs","playlist","minute","minutes","mix","for","queue","next","with","the","tracks","play","create","day","and","music") }.toSet()
        val related = groups.map { it.split(' ') }.filter { it.any(terms::contains) }.flatten().toSet()
        val source = (db.songsByCreateDateAsc().first() + db.localSongsByCreateDateAsc().first() +
            db.recentlyPlayedSongs(100).first()).distinctBy { it.id }
        val index = VibeIndex.get(ctx)
        val tags = HashMap<String,AudioRow>()
        val scores = HashMap<String,Float>()
        var goal: FloatArray? = null
        val lookup = source.associateBy { it.id }
        index.each(seed != null) { id, row ->
            if (lookup[id]?.let { signature(it) } == row.signature) {
                tags[id] = row.copy(vector = null)
                if (id == seed?.id) goal = row.vector
            }
        }
        if (seed == null && ModelPacks.ready(ctx,ModelPacks.vibe) && ModelPacks.capable(ctx)) {
            goal = ModelPacks.inference.withLock {
                runCatching { ModelPacks.session(ctx,Weight.Text).use { ClapEncoder.text(ctx,it,req.vibe) } }.getOrNull()
            }
        }
        val vector = goal
        if (vector != null) index.each(true) { id, row ->
            if (id in tags && row.vector != null) scores[id] = similarity(vector,row.vector)
        }
        val origin = seed?.let { tags[it.id] }
        val ranked = source.mapNotNull { s ->
            if (seed?.id == s.id) return@mapNotNull null
            val row = tags[s.id]
            if (req.bpm > 0 && (row == null || row.bpm !in 1..req.bpm)) return@mapNotNull null
            val label = (s.title+" "+s.artists.joinToString { it.name }+" "+s.song.genre.orEmpty()+" "+row?.tags.orEmpty()).lowercase()
            if (chip != null && chip !in label) {
                val matches = when (chip) {
                    "high energy" -> listOf("workout","energetic","running","gym","dance")
                    "late night" -> listOf("mellow","sleep","midnight","soft","ambient")
                    "focus" -> listOf("study","concentration","lofi","lo-fi")
                    "instrumental" -> listOf("karaoke","without vocals")
                    else -> listOf("singing","vocal mix")
                }
                if (matches.none { it in label }) return@mapNotNull null
            }
            var score = terms.count { it in label } * 1.0 + related.count { it in label } * .28
            if (origin != null && row != null) score += 2.0 / (1 + abs(row.energy-origin.energy) + abs(row.bpm-origin.bpm)/70f)
            if (seed?.artists?.any { a -> s.artists.any { it.name == a.name } } == true) score += 1
            scores[s.id]?.let { score += 2.0 + it*8 }
            if (terms.isNotEmpty() && score <= 0.0 && chip == null) null else s to score
        }.sortedByDescending { it.second }
        val result = ArrayList<MediaMetadata>()
        var played = 0
        for ((song,_) in ranked) {
            val length = song.song.duration
            if (seconds > 0 && (length <= 0 || length > seconds - played)) continue
            result += song.toMediaMetadata()
            played += length.coerceAtLeast(0)
            if (result.size == req.limit) break
        }
        Picks(req,result,ai != null,scores.size,played)
    }
}
