package com.mochyy.mochymusic.smart

import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.db.entities.PlaylistEntity
import com.mochyy.mochymusic.db.entities.PlaylistSongMap
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.models.toMediaMetadata
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.ui.theme.LocalMusicLook
import kotlinx.coroutines.*
import java.time.LocalDateTime
import com.mochyy.mochymusic.constants.*
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference

@Composable
internal fun SmartPanel(discoverOnOpen: Boolean = false, close: () -> Unit) {
    val ctx = LocalContext.current
    val player = LocalPlayerConnection.current ?: return
    val current by player.mediaMetadata.collectAsState()
    val db = player.database
    val scope = rememberCoroutineScope()
    val look = LocalMusicLook.current
    var text by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<Picks?>(null) }
    var llm by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Only local files are analysed. Streams use library metadata.") }
    var progress by remember { mutableFloatStateOf(-1f) }
    var installed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var source by remember(current?.id) { mutableStateOf<MediaMetadata?>(null) }
    var stems by remember(current?.id) { mutableStateOf<Stems.PairFiles?>(null) }
    var vocals by remember(current?.id) { mutableFloatStateOf(StemReader.mix.second) }
    var music by remember(current?.id) { mutableFloatStateOf(StemReader.mix.first) }
    fun job(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (c: CancellationException) { throw c }
            catch (_: OutOfMemoryError) { status = "Low memory. Search with library tags." }
            catch (_: LinkageError) { status = "Model runtime unavailable. Library tags still work." }
            catch (_: Exception) { status = "Could not finish. Check storage, connection and local file access." }
            finally { busy = false; progress = -1f }
        }
    }
    LaunchedEffect(current?.id) {
        installed = withContext(Dispatchers.IO) { ModelPacks.ready(ctx,ModelPacks.vibe) }
        val id = current?.id ?: return@LaunchedEffect
        val original = db.getSongById(id)?.takeIf { it.song.isLocal }?.toMediaMetadata() ?: return@LaunchedEffect
        source = original
        stems = withContext(Dispatchers.IO) { Stems.pair(ctx,original).takeIf { it.music.length()>44 && it.music.length()==it.vocals.length() } }
    }
    fun find(query: String, seed: MediaMetadata? = null) = job {
        text = query
        results = null
        status = "Searching your library…"
        val found = LibraryAssistant.query(ctx,db,query,seed,llm)
        results = found
        status = if (found.tracks.isEmpty()) "No library matches. Try a different filter."
            else "${found.tracks.size} songs · ${found.duration/60} min · " +
                (if (found.embedded > 0) "CLAP" else "Library tags") + if (found.model) " · Ollama" else ""
    }
    fun discover() = job {
        text = ""
        results = null
        status = "Matching your likes and recent plays…"
        val found = LibraryAssistant.discover(ctx, db)
        results = found
        status = when {
            found.tracks.isEmpty() -> "Save some songs or scan your local library to build a mix."
            found.embedded > 0 -> "Audio AI · Personal mix from your library"
            else -> "Personal mix · Library history and tags"
        }
    }
    LaunchedEffect(discoverOnOpen) { if (discoverOnOpen) discover() }
    val (transition, setTransition) = rememberEnumPreference(CrossmixModeKey, DefaultTransitionMode)
    val (tempo, setTempo) = rememberEnumPreference(CrossmixTempoMatchKey, CrossmixTempoMatch.FULL)
    val (always, setAlways) = rememberPreference(CrossmixAlwaysMixKey, true)
    val (_, enableFade) = rememberPreference(CrossfadeEnabledKey, false)
    val dj = transition == CrossmixMode.CROSSMIX && tempo != CrossmixTempoMatch.OFF && always
    fun mix() {
        val target = stems ?: return
        val original = source ?: return
        if (current?.id != original.id) return
        val at = player.effectivePositionMs
        val playing = player.player.playWhenReady
        val p = player.player
        val i = p.currentMediaItemIndex
        if (i !in 0 until p.mediaItemCount || p.currentMediaItem?.mediaId != original.id) return
        // Flush any audio that Media3 buffered using the old gains. Preserve the rest of the queue.
        val base = original.toMediaItem()
        val reset = music == 1f && vocals == 1f
        val media = if (reset) base else base.buildUpon().setUri(Uri.fromFile(target.music)).build()
        p.stop()
        StemReader.mix = music to vocals
        StemReader.active = if (reset) null else target
        p.replaceMediaItem(i,media)
        p.seekTo(i,at)
        p.prepare()
        p.playWhenReady = playing
        status = if (reset) "Original audio" else "Stem mix applied"
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Smart Music", color = look.highlight, fontWeight = FontWeight.Black, fontSize = 25.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy, onClick = { discover() }) { Text("Discover") }
            Spacer(Modifier.weight(1f))
            Text("DJ mode  ")
            Switch(checked = dj, onCheckedChange = { on ->
                setTransition(if (on) CrossmixMode.CROSSMIX else CrossmixMode.OFF)
                enableFade(on)
                setAlways(on)
                if (on) setTempo(CrossmixTempoMatch.GENTLE)
            })
        }
        Text("DJ mode blends tracks with gentle tempo matching. Switching it off disables transitions.",
            color = Color.LightGray, fontSize = 12.sp, lineHeight = 16.sp)
        OutlinedTextField(text, { text = it.take(400); results = null }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Describe your mix") }, placeholder = { Text("30-minute rainy study mix") }, maxLines = 3)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (word in listOf("High energy","Late night","Instrumental","Focus","Vocals")) {
                Text(word, color = Color.White, fontSize = 13.sp, modifier = Modifier.background(Color.White.copy(.10f),CircleShape)
                    .clickable(enabled = !busy) { find(word) }.padding(12.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy && text.isNotBlank(), onClick = { find(text) }) { Text("Find music") }
            TextButton(enabled = !busy && current != null, onClick = { find("Similar",current) }) { Text("Like this song") }
        }
        Text(status,color = Color.LightGray,fontSize = 13.sp,lineHeight = 18.sp)
        if (busy) {
            if (progress < 0f) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        results?.takeIf { it.tracks.isNotEmpty() }?.let { found ->
            val data = found.tracks
            Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                data.forEach { song ->
                    Text(song.title + "  ·  " + song.artists.joinToString { it.name }, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Button(enabled = !busy, onClick = {
                    when (found.request.action) {
                        Action.FILTER_LIBRARY -> { player.playQueue(ListQueue("Smart Music",data.map { it.toMediaItem() })); close() }
                        Action.QUEUE_NEXT -> { player.playNext(data.map { it.toMediaItem() }); close() }
                        Action.CREATE_PLAYLIST -> job {
                            db.withTransaction {
                                val playlist = PlaylistEntity(name = text.take(80),isLocal = true,bookmarkedAt = LocalDateTime.now())
                                insert(playlist)
                                data.forEachIndexed { i, song ->
                                    insert(song)
                                    insert(PlaylistSongMap(playlistId = playlist.id,songId = song.id,position = i))
                                }
                            }
                            status = "Saved to Library"
                            results = null
                        }
                    }
                }) { Text(when (found.request.action) {
                    Action.FILTER_LIBRARY -> "Play results"
                    Action.QUEUE_NEXT -> "Queue next"
                    Action.CREATE_PLAYLIST -> "Create playlist"
                }) }
                TextButton(enabled = !busy, onClick = { player.addToQueue(data.map { it.toMediaItem() }); close() }) { Text("Add to queue") }
            }
        }
        HorizontalDivider()
        Text("Optional models",fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Local Ollama · qwen2.5:3b", modifier = Modifier.weight(1f), fontSize = 14.sp)
            Switch(llm,{ llm = it })
        }
        Text("Sends only your prompt to localhost:11434. If unavailable, Playit uses local rules.",fontSize = 12.sp,lineHeight = 16.sp,color = Color.LightGray)
        TextButton(enabled = !busy, onClick = { job {
            if (!installed) {
                if (!ModelPacks.capable(ctx)) { status = "Low memory. Library filters remain available."; return@job }
                status = "Downloading CLAP from Hugging Face…"
                ModelPacks.install(ctx,ModelPacks.vibe) { progress = it }
                installed = true
            }
            VibeWorker.schedule(ctx,true)
            status = "Indexing scheduled while charging and idle"
        } }) { Text(if (installed) "Refresh audio index" else "Download CLAP · 162 MB") }
        HorizontalDivider()
        Text("Vocal remover",fontWeight = FontWeight.Bold)
        Text("For local tracks up to 20 min. Pause music during separation. Keep this panel open.",fontSize = 12.sp,lineHeight = 16.sp,color = Color.LightGray)
        if (stems == null) TextButton(enabled = !busy && source != null, onClick = { job {
            val song = source ?: return@job
            if (!ModelPacks.capable(ctx)) { status = "Not enough free memory for vocal removal"; return@job }
            if (player.isPlaying.value) { status = "Pause playback first"; return@job }
            status = "Preparing Open-Unmix…"
            ModelPacks.install(ctx,listOf(Weight.Vocals)) { progress = it }
            progress = -1f
            status = "Separating vocals on this device…"
            val built = Stems.separate(ctx,song) { progress = it }
            if (player.mediaMetadata.value?.id == song.id) stems = built
            status = "Stem mix ready"
        } }) { Text(if (source == null) "Start a local file first" else "Separate · Open-Unmix (36 MB once)") }
        else {
            Text("Vocals " + (vocals*100).toInt() + "%")
            Slider(vocals,{ vocals = it },onValueChangeFinished = { mix() })
            Text("Backing " + (music*100).toInt() + "%")
            Slider(music,{ music = it },onValueChangeFinished = { mix() })
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { vocals = 0f; music = 1f; mix() }) { Text("Karaoke") }
                TextButton(onClick = { vocals = 1f; music = 0f; mix() }) { Text("Solo vocals") }
                TextButton(onClick = { vocals = 1f; music = 1f; mix() }) { Text("Original") }
            }
        }
    }
}
