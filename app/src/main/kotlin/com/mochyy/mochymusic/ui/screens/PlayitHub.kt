package com.mochyy.mochymusic.ui.screens

import android.widget.Toast
import com.mochyy.mochymusic.ui.screens.devices.openPlayitConnect
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalDatabase
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.constants.*
import com.mochyy.mochymusic.db.entities.PlaylistEntity
import com.mochyy.mochymusic.db.entities.PlaylistSongMap
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.*
import com.mochyy.mochymusic.playback.openVideo
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.ui.theme.*
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.*
import java.time.LocalDateTime
import kotlin.math.roundToInt

// Independent of player binding, the selected feed filter and the scrolling shortcuts.
@Composable
internal fun PlayitConnectButton() {
    val devices = com.mochyy.mochymusic.ui.screens.devices.rememberDevicesLink()
    val sheets = com.mochyy.mochymusic.ui.component.LocalZoomOutOverlayState.current
    Box(
        Modifier.padding(end = 8.dp).height(48.dp).widthIn(max = 108.dp)
            .clip(CircleShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { sheets.openPlayitConnect(devices) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Connect", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(Color(0xFF183C32), CircleShape)
                .border(1.dp, Color(0xFF57CE9D), CircleShape).padding(horizontal = 13.dp, vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayitHub(nav: NavController) {
    val connection = LocalPlayerConnection.current ?: return
    val ctx = LocalContext.current
    val db = LocalDatabase.current
    val scope = rememberCoroutineScope()
    val look = LocalMusicLook.current
    var sheet by remember { mutableStateOf("") }
    var mood by remember { mutableStateOf(PlayitMix.now()) }
    var hour by remember { mutableIntStateOf(LocalDateTime.now().hour) }
    var busy by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    val seed by connection.mediaMetadata.collectAsState()
    val mixName = PlayitMix.now(hour).title
    fun note(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { com.mochyy.mochymusic.smart.VibeWorker.schedule(ctx.applicationContext) } }
        while (isActive) { hour = LocalDateTime.now().hour; delay(60_000) }
    }
    val glass by rememberPreference(GlassKey, true)
    val shape = RoundedCornerShape(23.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
        .clip(shape).background(Brush.linearGradient(listOf(
            lerp(Color(0xFF101B20), look.highlight, if (glass) .24f else .1f), Color(0xFF17191E), Color(0xFF251D30))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.25f), Color.White.copy(.04f), Color.White.copy(.12f))), shape)
        .padding(vertical = 13.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { mood = PlayitMix.now(hour); sheet = "mix" }) {
                Text("PLAYIT   /   FOR YOU", fontWeight = FontWeight.Black, letterSpacing = 1.5.sp, fontSize = 10.sp, color = look.highlight)
                Text("$mixName Flow", fontSize = 23.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
            Button(enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = look.accent, contentColor = look.ink),
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val tracks = makeMix(ctx, db, connection, PlayitMix.FLOW).take(12)
                            if (tracks.isNotEmpty()) connection.playQueue(FlowQueue("$mixName Flow", tracks))
                            else if (seed != null) connection.startRadioSeamlessly()
                            else note("Play or save a few songs first")
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { note("Could not start Flow") }
                        finally { busy = false }
                    }
                }) { Text(if (busy) "Mixing…" else "▶  Flow", fontWeight = FontWeight.Bold) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            HubChip("AI DJ") { sheet = "discovery" }
            HubChip("Smart Music") { sheet = "smart" }
            HubChip("YouTube link") { sheet = "video" }
            HubChip("Moods") { mood = PlayitMix.now(hour); sheet = "mix" }
            HubChip("AI picks") { mood = PlayitMix.PICKS; sheet = "mix" }
            HubChip("Queues") { sheet = "queues" }
            HubChip("Jam") { nav.navigate("together?local=true") }
            HubChip("Sound") { sheet = "audio" }
            HubChip("Accounts") { nav.navigate("import_providers") }
        }
    }
    if (sheet.isEmpty()) return
    ModalBottomSheet(onDismissRequest = { sheet = "" }, containerColor = Color(0xFF131416),
        contentColor = Color.White, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp).imePadding()) {
            when (sheet) {
                "discovery", "smart" -> com.mochyy.mochymusic.smart.SmartPanel(discoverOnOpen = sheet == "discovery") { sheet = "" }
                "video" -> {
                    var input by remember { mutableStateOf("") }
                    val link = remember(input) { VideoLink.parse(input) }
                    Text("Play a YouTube link", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(input, { input = it.take(8192) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Paste a video, Shorts or Music URL") }, maxLines = 3)
                    Button(enabled = link != null, onClick = { link?.let { connection.openVideo(it) }; sheet = "" }) { Text("Play") }
                }
                "queues" -> QueueBank { sheet = "" }
                "audio" -> SoundControls { sheet = ""; nav.navigate(it) }
                else -> {
                    var tracks by remember { mutableStateOf<List<MediaMetadata>?>(null) }
                    var saving by remember { mutableStateOf(false) }
                    val radioId = if (mood == PlayitMix.RADIO) seed?.id else null
                    LaunchedEffect(mood, radioId) {
                        tracks = null
                        unavailable = false
                        try {
                            tracks = if (mood == PlayitMix.RADIO && seed == null) emptyList()
                                else makeMix(ctx, db, connection, mood, seed)
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { tracks = emptyList(); unavailable = true }
                    }
                    Text(mood.title, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                        items(PlayitMix.entries.toList()) { mode -> HubChip(mode.title, mood == mode) { mood = mode } }
                    }
                    val data = tracks
                    if (data == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else if (data.isEmpty()) Text(when {
                        unavailable -> "Could not read the library."
                        mood == PlayitMix.SKIPS -> "Songs skipped twice within 30 seconds appear here."
                        mood == PlayitMix.RADIO -> "Start a song to find similar music."
                        else -> "Play or save some songs to build this mix."
                    }, color = Color.LightGray)
                    else {
                        val title = if (mood == PlayitMix.RADIO) data.first().title + " radio" else mood.title
                        fun play(index: Int) {
                            val items = data.drop(index) + data.take(index)
                            connection.playQueue(if (mood == PlayitMix.FLOW || mood == PlayitMix.RADIO) FlowQueue(title, items)
                                else ListQueue(title, items.map { it.toMediaItem() }))
                            sheet = ""
                        }
                        if (mood == PlayitMix.PICKS || mood == PlayitMix.RADIO)
                            Text(if (mood == PlayitMix.PICKS) "Learns from plays, likes and early skips on this phone."
                                else "Matches analysed songs by tempo and sound. Uses genre and play history where analysis is missing.",
                                fontSize = 13.sp, color = Color.LightGray, lineHeight = 17.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { play(0) }) { Text("Play all") }
                            TextButton(enabled = !saving, onClick = {
                                saving = true
                                scope.launch {
                                    try {
                                        db.withTransaction {
                                            val target = PlaylistEntity(name = title, isLocal = true, bookmarkedAt = LocalDateTime.now())
                                            insert(target)
                                            data.forEachIndexed { i, song ->
                                                insert(song)
                                                insert(PlaylistSongMap(playlistId = target.id, songId = song.id, position = i))
                                            }
                                        }
                                        note("Saved to Library")
                                    } catch (cancel: CancellationException) { throw cancel }
                                    catch (_: Exception) { note("Could not save playlist") }
                                    finally { saving = false }
                                }
                            }) { Text("Save playlist") }
                        }
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 410.dp)) {
                            itemsIndexed(data, key = { _, song -> song.id }) { index, track ->
                                Row(Modifier.fillMaxWidth().clickable { play(index) }.padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    AsyncImage(track.thumbnailUrl, null, Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)), contentScale = ContentScale.Crop)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(track.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.artists.joinToString { it.name }, fontSize = 13.sp, color = Color.LightGray, maxLines = 1)
                                    }
                                    TextButton(onClick = { connection.playNext(track.toMediaItem()); note("Playing next") }) { Text("Next") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubChip(label: String, selected: Boolean = false, click: () -> Unit) {
    val look = LocalMusicLook.current
    Box(Modifier.clip(CircleShape).background(if (selected) look.accent else Color.White.copy(.105f)).clickable(onClick = click)
        .padding(horizontal = 14.dp, vertical = 11.dp)) {
        Text(label, color = if (selected) look.ink else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun QueueBank(close: () -> Unit) {
    val ctx = LocalContext.current
    val connection = LocalPlayerConnection.current ?: return
    val store = remember { PlayitQueues(ctx) }
    val scope = rememberCoroutineScope()
    var names by remember { mutableStateOf(store.names()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    fun perform(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { block(); names = store.names() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { Toast.makeText(ctx, "Start a local queue on this phone first", Toast.LENGTH_SHORT).show() }
            finally { busy = false }
        }
    }
    Text("Your queues", fontSize = 26.sp, fontWeight = FontWeight.Black)
    Text("Name the current queue. Switching saves your place in the queue you leave.", fontSize = 14.sp, color = Color.LightGray)
    OutlinedTextField(input, { input = it.take(48) }, singleLine = true, label = { Text("Queue name") }, modifier = Modifier.fillMaxWidth())
    Button(enabled = !busy && input.isNotBlank() && input.trim() !in names, onClick = {
        val name = input.trim()
        perform { store.save(connection.player, name); input = "" }
    }) { Text("Save current queue") }
    LazyColumn(Modifier.heightIn(max = 310.dp)) {
        items(names) { name ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { perform { if (store.current != name) store.switch(connection, name) else store.save(connection.player, name); close() } }) { Text(if (store.current == name) "Save place" else "Resume") }
                TextButton(enabled = !busy, onClick = { confirm = name }) { Text("Delete") }
            }
        }
    }
    confirm?.let { name ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Delete $name?") },
            confirmButton = { TextButton(onClick = { store.delete(name); names = store.names(); confirm = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

@Composable
private fun SoundControls(open: (String) -> Unit) {
    val (mode, setMode) = rememberEnumPreference(CrossmixModeKey, DefaultTransitionMode)
    val (duration, setDuration) = rememberPreference(CrossfadeDurationKey, 5f)
    val (enabled, setEnabled) = rememberPreference(CrossfadeEnabledKey, false)
    val (tempo, setTempo) = rememberEnumPreference(CrossmixTempoMatchKey, CrossmixTempoMatch.FULL)
    val service = LocalPlayerConnection.current?.service
    val timer = remember(service) { runCatching { service?.sleepTimer }.getOrNull() }
    var seconds by remember(mode, duration, enabled) { mutableFloatStateOf(if (mode == CrossmixMode.OFF && !enabled) 0f else duration.coerceIn(0f,12f)) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Sound", fontSize = 26.sp, fontWeight = FontWeight.Black)
        Text(if (mode == CrossmixMode.CROSSMIX) "Smart transitions" else "Crossfade  ·  " + seconds.roundToInt() + " s")
        Slider(seconds, { seconds = it }, valueRange = 0f..12f, steps = 11, onValueChangeFinished = {
            setDuration(seconds.coerceAtLeast(1f))
            setMode(if (seconds < 1f) CrossmixMode.OFF else CrossmixMode.MANUAL_CROSSFADE)
            setEnabled(seconds >= 1f)
        })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Smart mix with tempo matching", modifier = Modifier.weight(1f))
            Switch(mode == CrossmixMode.CROSSMIX && tempo != CrossmixTempoMatch.OFF, onCheckedChange = {
                setMode(if (it) CrossmixMode.CROSSMIX else CrossmixMode.OFF); setEnabled(it); setTempo(if (it) CrossmixTempoMatch.FULL else CrossmixTempoMatch.OFF)
            })
        }
        Row {
            TextButton(onClick = { open("audio_lab") }) { Text("Audio Lab") }
            TextButton(onClick = { open("crossmix_settings") }) { Text("Transitions") }
        }
        if (timer != null) {
            Text("Sleep timer", fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(15,30,60,-1).forEach { m ->
                    HubChip(if (m < 0) "Track end" else if (m == 60) "1 hr" else "${m}m") { timer.start(m) }
                }
                if (timer.isActive) HubChip("Cancel", true) { timer.clear() }
            }
            Text(if (timer.isActive) "Timer on · fades over the last 10 seconds" else "Fades out over 10 seconds",
                modifier = Modifier.padding(top = 8.dp), fontSize = 13.sp, color = Color.LightGray)
        }
    }
}
