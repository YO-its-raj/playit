package com.mochyy.mochymusic.playback

import android.content.Context
import com.mochyy.mochymusic.crossmix.TrackAnalysis
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.db.entities.Song
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.models.toMediaMetadata
import com.mochyy.mochymusic.playback.queues.Queue
import com.mochyy.mochymusic.utils.NotRecommended
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.math.*
import java.time.LocalTime

internal enum class PlayitMix(val title: String, val terms: String = "") {
    FLOW("Flow"), PICKS("AI picks"), RADIO("Sound radio"),
    LIFT("Energy", "dance|party|dancehall|workout|edm|pop|gym|house|funk|disco|bhangra|punjabi|club|rock"),
    CHILL("Chill", "acoustic|lo.?fi|dream|chill|soft|ambient|calm|slowed|rain|unplugged|sukoon"),
    FOCUS("Focus", "study|focus|instrumental|piano|classical|ambient|jazz|beats|lo.?fi"),
    LOVE("Romance", "love|romance|romantic|pyaar|pyar|dil|ishq|mohabbat|heart|ballad"),
    NIGHT("Late night", "night|moon|midnight|raat|dream|sleep|quiet|slowed|ambient|lo.?fi"),
    TOP("Most played"), NEW("Recently added"), FORGOTTEN("Forgotten favorites"), SKIPS("Often skipped");

    companion object {
        fun now(hour: Int = LocalTime.now().hour) = when (hour) {
            in 6..10 -> LIFT
            in 11..16 -> FOCUS
            in 17..21 -> CHILL
            else -> NIGHT
        }
    }
}

// Learn preference for artists, genres and title tokens directly on this device.
// A smoothed Bernoulli estimate keeps an artist with one play from dominating the feed.
private class Taste(songs: List<Song>, skips: Map<String,*>) {
    private val counts = HashMap<String, Pair<Double, Double>>()
    private val split = Regex("[^\\p{L}\\p{N}]+")
    private fun tokens(song: Song) = buildSet {
        song.artists.forEach { add("artist:" + it.name.lowercase()) }
        song.song.genre?.let { add("genre:" + it.lowercase()) }
        split.split(song.title.lowercase()).filter { it.length >= 4 }.take(6).forEach { add(it) }
    }
    init {
        for (song in songs) {
            val like = (if (song.song.liked) 3.0 else 0.0) + ln1p(song.song.totalPlayTime.coerceAtLeast(0) / 120000.0)
            val skip = (skips[song.id] as? Int ?: 0).toDouble()
            for (token in tokens(song)) {
                val old = counts[token] ?: (0.0 to 0.0)
                counts[token] = old.first + like to old.second + skip + 1.0
            }
        }
    }
    fun estimate(song: Song): Double {
        val keys = tokens(song)
        return keys.sumOf {
            val (yes, no) = counts[it] ?: (0.0 to 0.0)
            (yes + 1.0) / (yes + no + 2.0)
        } / keys.size.coerceAtLeast(1)
    }
}

private data class Features(val bpm: Float, val energy: Float, val bright: Float,
    val pulse: Float, val acoustic: Float, val valence: Float) {
    fun distance(o: Features) = abs(bpm-o.bpm)/80f + abs(energy-o.energy) +
        abs(bright-o.bright) * .4f + abs(pulse-o.pulse) + abs(acoustic-o.acoustic) + abs(valence-o.valence)
}

private fun TrackAnalysis.features() = Features(bpm ?: 100f, vibe.energy, vibe.brightness, vibe.danceability,
    (1f - .6f * vibe.bassWeight - .4f * vibe.danceability).coerceIn(0f,1f),
    (.55f * vibe.brightness + if (vibe.minor) .1f else .4f).coerceIn(0f,1f))

internal suspend fun makeMix(ctx: Context, db: MusicDatabase, connection: PlayerConnection,
    choice: PlayitMix, seed: MediaMetadata? = null): List<MediaMetadata> = withContext(Dispatchers.IO) {
    val skipped = ctx.getSharedPreferences("playit.skips", Context.MODE_PRIVATE).all
    val songs = when (choice) {
        PlayitMix.TOP -> db.mostPlayedSongs(0L, 60).first()
        PlayitMix.FORGOTTEN -> db.forgottenFavorites().first()
        PlayitMix.NEW -> db.songsByCreateDateAsc().first().asReversed()
        PlayitMix.SKIPS -> skipped.entries.filter { (it.value as? Int ?: 0) >= 2 }
            .sortedByDescending { it.value as Int }.take(60).mapNotNull { db.getSongById(it.key) }
        else -> {
            val library = (db.recentlyPlayedSongs(180).first() + db.randomLikedSongs(160) +
                db.songsByCreateDateAsc().first().takeLast(400) + db.quickPicks().first())
                .distinctBy { it.id }.filter { it.id !in NotRecommended.songs }
            val taste = Taste(library, skipped)
            val mode = if (choice == PlayitMix.FLOW) PlayitMix.now() else choice
            val words = mode.terms.takeIf(String::isNotEmpty)?.toRegex(RegexOption.IGNORE_CASE)
            val source = seed?.takeIf { mode == PlayitMix.RADIO }?.let { connection.cachedTrackAnalysis(it.id)?.features() }
            val sourceGenre = seed?.takeIf { mode == PlayitMix.RADIO }?.let { db.getSongById(it.id)?.song?.genre }
            val tracks = library.mapIndexed { i, song ->
                ensureActive()
                val audio = if (i < 120 && mode != PlayitMix.PICKS) connection.cachedTrackAnalysis(song.id)?.features() else null
                val label = listOfNotNull(song.title, song.song.albumName, song.song.genre).joinToString(" ")
                val match = if (words?.containsMatchIn(label) == true) 2.5 else 0.0
                val sound = when {
                    audio == null -> 0f
                    source != null -> 6f / (1f + source.distance(audio))
                    mode == PlayitMix.LIFT -> audio.pulse + audio.energy
                    mode == PlayitMix.CHILL || mode == PlayitMix.NIGHT -> 1f - audio.energy + audio.acoustic
                    mode == PlayitMix.FOCUS -> 1f - audio.pulse
                    mode == PlayitMix.LOVE -> audio.valence
                    else -> 0f
                }
                val genre = if (sourceGenre != null && sourceGenre == song.song.genre) 1.0 else 0.0
                val prediction = taste.estimate(song) * (if (mode == PlayitMix.PICKS) 5.0 else 1.8)
                val score = prediction + match + sound + genre + Math.random() * .45 -
                    (skipped[song.id] as? Int ?: 0) * .28
                song to score
            }.sortedByDescending { it.second }.map { it.first }
            if (choice == PlayitMix.FLOW) {
                val (favorites, rest) = tracks.partition { it.song.liked }
                buildList {
                    for (i in 0 until maxOf(favorites.size,rest.size)) {
                        favorites.getOrNull(i)?.let(::add)
                        rest.getOrNull(i)?.let(::add)
                    }
                }
            } else tracks
        }
    }
    val results = songs.distinctBy { it.id }.take(60).map { it.toMediaMetadata() }
    if (choice == PlayitMix.RADIO && seed != null) listOf(seed) + results.filter { it.id != seed.id } else results
}

internal class FlowQueue(private val name: String, private val tracks: List<MediaMetadata>) : Queue {
    override val isSongRadio = true
    override val preloadItem = tracks.first()
    override suspend fun getInitialStatus() = Queue.Status(name, tracks.map { it.toMediaItem() }, 0)
    override fun hasNextPage() = false
    override suspend fun nextPage() = emptyList<androidx.media3.common.MediaItem>()
}

// Play the seed immediately. Resolve audio neighbours before the service requests additional radio pages.
internal class SoundRadio(private val ctx: Context, private val db: MusicDatabase,
    private val connection: PlayerConnection, override val preloadItem: MediaMetadata) : Queue {
    override val isSongRadio = true
    override suspend fun getInitialStatus(): Queue.Status {
        val seed = preloadItem.toMediaItem()
        val found = try {
            withTimeoutOrNull(12_000L) {
                if (withContext(Dispatchers.IO) { connection.cachedTrackAnalysis(preloadItem.id) } == null)
                    connection.service.soundSample(seed)
            }
            makeMix(ctx, db, connection, PlayitMix.RADIO, preloadItem).take(12).map { it.toMediaItem() }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { listOf(seed) }
        return Queue.Status(preloadItem.title + " radio", found, 0)
    }
    override fun hasNextPage() = false
    override suspend fun nextPage() = emptyList<androidx.media3.common.MediaItem>()
}
