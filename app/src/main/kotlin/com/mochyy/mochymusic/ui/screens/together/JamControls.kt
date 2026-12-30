package com.mochyy.mochymusic.ui.screens.together

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.mochyy.mochymusic.LocalDatabase
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.*
import com.mochyy.mochymusic.social.SharedTrack
import com.mochyy.mochymusic.together.RoomUi
import com.mochyy.mochymusic.together.Together
import kotlinx.coroutines.*

@Composable
internal fun JamControls(room: RoomUi, together: Together) {
    val ctx = LocalContext.current
    val connection = LocalPlayerConnection.current ?: return
    val db = LocalDatabase.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var picks by remember { mutableStateOf<List<MediaMetadata>?>(null) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)
        .background(Color.Black.copy(.29f), RoundedCornerShape(20.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Jam queue", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val text = "Join my Playit Jam on the same Wi-Fi · " + room.code + "\nplayit://jam/" + room.code
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text), "Share Jam"))
            }) { Text("Invite", color = Color.White) }
        }
        Text("Vote or move songs. The host adds the list to Up next.", color = Color.White.copy(.75f), fontSize = 12.sp, lineHeight = 16.sp)
        room.suggestions.forEachIndexed { i, row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.track.title, Modifier.weight(1f), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { together.jamEdit(row.id, "vote") }) {
                    Text("♥ " + row.voters.size, color = if (row.voters.any { it == room.memberId }) Color(0xFF59FFC2) else Color.White)
                }
                Text("↑", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable(enabled = i > 0) { together.jamEdit(row.id, "raise") }.padding(11.dp))
                Text("↓", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable(enabled = i < room.suggestions.lastIndex) { together.jamEdit(row.id, "lower") }.padding(11.dp))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(enabled = !working, onClick = {
                if (picks != null) { picks = null; return@TextButton }
                working = true
                scope.launch {
                    try {
                        picks = makeMix(ctx, db, connection, PlayitMix.PICKS)
                            .filter { it.id.matches(Regex("[a-zA-Z0-9_-]{11}")) }.take(6)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { picks = emptyList() }
                    finally { working = false }
                }
            }) { Text(if (picks == null) "AI suggestions" else "Hide picks", color = Color.White) }
            if (room.isHost && room.suggestions.isNotEmpty()) Button(onClick = { together.queueJam() }) { Text("Play next") }
        }
        picks?.let { suggestions ->
            if (suggestions.isEmpty()) Text("Listen to a few online songs first.", color = Color.White)
            suggestions.forEach { song ->
                Text("+  " + song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White,
                    modifier = Modifier.fillMaxWidth().clickable {
                        together.suggest(SharedTrack(yt = song.id, title = song.title, artists = song.artists.map { it.name },
                            album = song.album?.title, durationMs = song.duration * 1000L, thumb = song.thumbnailUrl))
                        picks = picks?.filterNot { it.id == song.id }
                    }.padding(vertical = 10.dp))
            }
        }
    }
}
