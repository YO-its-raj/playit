package com.mochyy.mochymusic.ui.player.kinetic

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.lyrics.*
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.ui.theme.ArtworkPaletteRepository
import com.mochyy.mochymusic.ui.theme.KineticSizeKey
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.*

private val modeKey = stringPreferencesKey("kinetic.mode")
private val lensKey = stringPreferencesKey("kinetic.lens")
private val powerKey = floatPreferencesKey("kinetic.amount")
private val scrollKey = booleanPreferencesKey("kinetic.scroll")

internal fun cues(entries: List<LyricsEntry>): List<Cue> =
    entries.asSequence().filter { !it.isBackground && it.text.isNotBlank() && it.time >= 0 }
        .sortedBy { it.time }.take(2000).map { line ->
            val text = line.text.take(650)
            var start = 0
            val words = (line.syllables ?: line.words).orEmpty().mapNotNull { timed ->
                val word = timed.text.trim()
                if (word.isBlank() || !timed.startTime.isFinite() || !timed.endTime.isFinite()) return@mapNotNull null
                val ix = text.indexOf(word, start, ignoreCase = true)
                if (ix < 0) return@mapNotNull null
                start = ix + word.length
                Word((timed.startTime*1000).toLong(), (timed.endTime*1000).toLong(), ix, start)
            }
            Cue(line.time, text, words)
        }.toList()

@Composable
internal fun KineticPanel(meta: MediaMetadata?, source: List<LyricsEntry>, active: Boolean, preview: Boolean,
    playing: Boolean, reduced: Boolean, duration: Long, fallback: Color,
    scroll: @Composable (List<LyricsEntry>) -> Unit) {
    val conn = LocalPlayerConnection.current ?: return
    val ctx = LocalContext.current
    val id = meta?.id ?: return
    val (mode, chooseMode) = rememberEnumPreference(modeKey, TypeMode.Auto)
    val (lens, chooseLens) = rememberEnumPreference(lensKey, Lens.Follow)
    val (intensity, setIntensity) = rememberPreference(powerKey, .75f)
    val (standard, chooseScroll) = rememberPreference(scrollKey, false)
    val size by rememberPreference(KineticSizeKey, 1f)
    val saved by conn.lyricsOffsetMs.collectAsState()
    var shift by remember(id, saved) { mutableIntStateOf(saved) }
    var edit by remember { mutableStateOf("") }
    var foreground by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        foreground = true
        onPauseOrDispose { foreground = false }
    }
    val visible = active && !preview && foreground
    val animate = visible && !reduced && !standard && playing
    val audio = remember(id) { KineticAudio() }
    LaunchedEffect(audio, animate, intensity > 0f) {
        if (animate && intensity > 0f) audio.listen()
    }
    var extra by remember(id) { mutableStateOf(emptyList<LyricsEntry>()) }
    // Prefer the app's cached synced lyrics, including user-edited LRC and word timing.
    LaunchedEffect(id, visible, source.isEmpty()) {
        if (!visible || source.isNotEmpty() || extra.isNotEmpty()) return@LaunchedEffect
        delay(1800)
        if (com.mochyy.mochymusic.utils.OfflineMode.isOn) return@LaunchedEffect
        extra = withContext(Dispatchers.IO) {
            val provider = LyricsProviderRegistry.getProviderByName("LrcLib") ?: return@withContext emptyList()
            try {
                if (!provider.isEnabled(ctx)) return@withContext emptyList()
                val raw = provider.getLyrics(id, meta.title, meta.artists.joinToString { it.name }, meta.duration, meta.album?.title)
                    .getOrNull() ?: return@withContext emptyList()
                LyricsUtils.parseLyricsCached(raw).takeUnless { LyricsUtils.isUnsynced(it) }.orEmpty()
                    .filter { it.text.isNotBlank() && !it.isBackground }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
        }
    }
    val lines = source.ifEmpty { extra }
    var tint by remember(id) { mutableStateOf(fallback) }
    LaunchedEffect(meta.thumbnailUrl, visible) {
        if (visible) ArtworkPaletteRepository.load(ctx,meta.thumbnailUrl)?.let { tint = lerp(it.themeColor, Color.White, .47f) }
    }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if ((standard || reduced) && lines.isNotEmpty()) scroll(lines)
            else {
                val width = (constraints.maxWidth * .89f).toInt().coerceAtLeast(1)
                val font = with(LocalDensity.current) { (38f * size).sp.toPx() }.coerceAtMost(width * .158f)
                var rows by remember(id, width, font) { mutableStateOf(emptyList<Lettering>()) }
                LaunchedEffect(lines, width, font, id) {
                    rows = withContext(Dispatchers.Default) {
                        cues(lines).ifEmpty { listOf(Cue(0, meta.title.take(320))) }.map {
                            ensureActive()
                            Lettering(it, width, font)
                        }
                    }
                }
                // A paused seek invalidates the View without subscribing the whole player to frame ticks.
                val pausedPosition = if (animate) null else conn.uiState.progressState.collectAsState().value.position
                AndroidView(factory = { KineticView(it) }, modifier = Modifier.fillMaxSize(), update = { stage ->
                    stage.bind(rows)
                    stage.lens = if (reduced) Lens.Off else lens
                    stage.mode = mode
                    stage.strength = intensity
                    stage.running = animate
                    stage.duration = duration
                    stage.titleOnly = lines.isEmpty()
                    stage.accent = tint.toArgb()
                    stage.audio = audio
                    stage.readPosition = { (pausedPosition ?: conn.effectivePositionMs) + shift }
                    stage.onSeek = { conn.seekTo((it - shift).coerceAtLeast(0L)) }
                    stage.contentDescription = meta.title
                    stage.invalidate()
                })
            }
        }
        if (!preview) {
            if (edit.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                val offset = edit == "sync"
                val value = if (offset) shift.coerceIn(-500,500).toFloat() else intensity
                Slider(value, onValueChange = { if (offset) shift = it.toInt() else setIntensity(it) },
                    modifier = Modifier.weight(1f), valueRange = if (offset) -500f..500f else 0f..1.5f,
                    onValueChangeFinished = {
                        if (offset) {
                            val target = shift
                            conn.database.query { updateLyricsOffset(id, target) }
                        }
                    })
                TextButton(onClick = { edit = "" }) { Text("Done",color = Color.White) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(if (standard) "Scrolling" else "Kinetic") { chooseScroll(!standard) }
                if (!standard) {
                    Pill(mode.name) { chooseMode(TypeMode.entries[(mode.ordinal+1)%TypeMode.entries.size]) }
                    Pill("Cam · " + lens.name) { chooseLens(Lens.entries[(lens.ordinal+1)%Lens.entries.size]) }
                    Pill("Beat " + (intensity*100).toInt() + "%") { edit = if (edit == "power") "" else "power" }
                }
                Pill((if (shift >= 0) "+" else "") + shift + " ms") { edit = if (edit == "sync") "" else "sync" }
            }
        }
    }
}

@Composable
private fun Pill(name: String, click: () -> Unit) {
    Text(name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.background(Color.White.copy(.14f), CircleShape).clickable(onClick = click)
            .padding(horizontal = 12.dp, vertical = 11.dp))
}
