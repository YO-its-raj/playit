package com.mochyy.mochymusic.playback

import android.content.Context
import androidx.media3.common.Player
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.queues.ListQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Store the queue as data, never as a saved stream URL. Resolve through the normal source chain on restore.
internal class PlayitQueues(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("playit.queues", Context.MODE_PRIVATE)
    val current get() = prefs.getString("active", null)
    fun names() = prefs.all.keys.filter { it.startsWith("q.") }.map { it.removePrefix("q.") }.sorted()
    fun delete(name: String) {
        prefs.edit().apply { remove("q.$name"); if (name == current) remove("active") }.apply()
    }

    private fun encode(m: MediaMetadata) = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("duration", m.duration)
        put("thumbnail", m.thumbnailUrl); put("local", m.localUri); put("video", m.musicVideoType)
        put("explicit", m.explicit); put("album", m.album?.id); put("albumTitle", m.album?.title)
        put("artists", JSONArray().apply {
            m.artists.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
        })
    }
    private fun decode(o: JSONObject): MediaMetadata {
        fun JSONObject.optional(key: String) = if (isNull(key)) null else getString(key)
        val names = o.getJSONArray("artists")
        return MediaMetadata(
            id = o.getString("id"), title = o.getString("title"), duration = o.getInt("duration"),
            thumbnailUrl = o.optional("thumbnail"), localUri = o.optional("local"), musicVideoType = o.optional("video"),
            explicit = o.optBoolean("explicit"), album = o.optional("album")?.let { MediaMetadata.Album(it, o.getString("albumTitle")) },
            artists = List(names.length()) { i -> names.getJSONObject(i).let { MediaMetadata.Artist(it.optional("id"), it.getString("name")) } },
        )
    }
    suspend fun save(player: Player, name: String, activate: Boolean = true) {
        val index = player.currentMediaItemIndex
        val at = player.currentPosition.coerceAtLeast(0L)
        val items = List(player.mediaItemCount) { requireNotNull(player.getMediaItemAt(it).metadata) }
        require(index in items.indices && name.isNotBlank())
        withContext(Dispatchers.IO) {
            val data = JSONObject().put("index", index).put("at", at).put("tracks", JSONArray().apply { items.forEach { put(encode(it)) } })
            val edit = prefs.edit().putString("q.$name", data.toString())
            if (activate) edit.putString("active", name)
            check(edit.commit())
        }
    }
    suspend fun switch(connection: PlayerConnection, name: String) {
        val target = withContext(Dispatchers.IO) {
            val data = JSONObject(requireNotNull(prefs.getString("q.$name", null)))
            val list = data.getJSONArray("tracks")
            ListQueue(title = name, items = List(list.length()) { decode(list.getJSONObject(it)).toMediaItem() },
                startIndex = data.getInt("index"), position = data.getLong("at"), exactHandoff = true)
        }
        if (current != name && connection.player.mediaItemCount > 0) {
            val previous = current ?: generateSequence(1) { it + 1 }.map { if (it == 1) "Main" else "Main $it" }.first { it !in names() }
            save(connection.player, previous, activate = false)
        }
        connection.playQueue(target)
        prefs.edit().putString("active", name).apply()
    }
}
