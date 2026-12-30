package com.mochyy.mochymusic.playback

import android.widget.Toast
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.models.toMediaMetadata
import com.mochyy.mochymusic.playback.queues.ListQueue
import kotlinx.coroutines.*

internal fun PlayerConnection.openVideo(link: VideoLink) {
    videoLoad?.cancel()
    videoLoad = scope.launch(Dispatchers.Main.immediate) {
        val song = try {
            withTimeoutOrNull(20000L) {
                withContext(Dispatchers.IO) {
                    CatalogBackend.queue(listOf(link.id)).getOrNull()?.firstOrNull { it.id == link.id }?.toMediaMetadata()
                        ?: CatalogBackend.getMediaInfo(link.id).getOrNull()?.takeIf { it.videoId == link.id }?.let {
                            MediaMetadata(link.id, it.title ?: "YouTube", listOf(MediaMetadata.Artist(it.authorId, it.author.orEmpty())),
                                -1, thumbnailUrl = "https://i.ytimg.com/vi/" + link.id + "/hqdefault.jpg")
                        }
                }
            }
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }
        ensureActive()
        if (song == null) Toast.makeText(context, "This video is unavailable from your music source.", Toast.LENGTH_LONG).show()
        else {
            val offset = if (song.duration > 0 && link.startMs >= song.duration * 1000L) 0L else link.startMs
            playQueue(ListQueue(song.title, listOf(song.toMediaItem()), position = offset))
        }
    }
}
