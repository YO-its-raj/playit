package com.mochyy.mochymusic.ui.player.styles

import android.content.Context
import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.crossmix.TrackAnalysis
import com.mochyy.mochymusic.lyrics.LyricsEntry
import com.mochyy.mochymusic.ui.player.customize.AppleMusicBackground
import com.mochyy.mochymusic.ui.theme.*
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.*
import java.util.Locale

@Composable
internal fun KineticPlayer(actions: StyleActions, modifier: Modifier, preview: Boolean) {
    val connection = LocalPlayerConnection.current ?: return
    val track = rememberStyleTrack()
    val meta by connection.mediaMetadata.collectAsState()
    val lyrics = rememberStyleLyrics(readings = !preview)
    val playing by connection.isPlaying.collectAsState()
    val visible = rememberStyleShowing()
    val reduced by rememberPreference(ReduceKey, false)
    val glass by rememberPreference(GlassKey, true)
    val custom by rememberPreference(WallKey, "")
    val live = !preview && visible() && !reduced
    val position = rememberLivePosition(live)
    val duration = rememberDurationMs()
    val accent = LocalMusicLook.current.highlight
    val tones = rememberStyleTones().copy(ink = Color.White, chip = Color.White.copy(.15f))
    StyleFrame(preview, modifier, tones, background = {
        AppleMusicBackground(track.artwork, live && playing, Modifier.fillMaxSize())
        if (custom.isNotEmpty() && !preview && visible()) CanvasLayer(custom, live, playing)
        Spacer(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            Color.Black.copy(.59f), Color.Black.copy(.38f), Color.Black.copy(.82f)
        ))))
    }) { landscape, open, menu ->
        val inset = styleInsets(landscape)
        val edge = if (landscape) 6.dp else 48.dp
        val pad = if (landscape) 14.dp else 22.dp
        Column(Modifier.fillMaxSize().padding(inset.start + pad, inset.top + edge, inset.end + pad, inset.bottom + 10.dp)) {
            Row(Modifier.padding(end = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(track.artwork, null, Modifier.size(if (landscape) 36.dp else 48.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(track.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = Color.White.copy(.72f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val lines = lyrics.lines.takeIf { lyrics.mediaId == meta?.id }.orEmpty()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                com.mochyy.mochymusic.ui.player.kinetic.KineticPanel(
                    meta, lines, visible(), preview, playing, reduced, duration, accent
                ) { words ->
                    KineticLines(words, position.withLyricsOffset(), accent, reduced, landscape) {
                        connection.seekTo((it - connection.lyricsOffsetMs.value).coerceAtLeast(0L))
                    }
                }
            }
            val radius = RoundedCornerShape(30.dp)
            Column(Modifier.fillMaxWidth().clip(radius).then(if (glass) Modifier
                .background(Brush.linearGradient(listOf(Color.White.copy(.21f), Color.White.copy(.06f), accent.copy(.14f))))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.52f), Color.White.copy(.06f), Color.White.copy(.31f))), radius)
                else Modifier.background(Color(0xFF161619))).padding(horizontal = 18.dp, vertical = if (landscape) 4.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                KineticWave(meta?.id, position, duration, accent, live, landscape)
                TransportCircles(tones, if (landscape) 38.dp else 50.dp, spacing = 20.dp)
            }
        }
        StyleMenu(open, menu, tones, actions, atBottom = false, end = inset.end + pad,
            edge = inset.top + edge, buttonSize = 38.dp, queue = true)
    }
}

@Composable
private fun KineticLines(lines: List<LyricsEntry>, clock: LivePosition, accent: Color, reduced: Boolean, wide: Boolean, seek: (Long) -> Unit) {
    val scale by rememberPreference(KineticSizeKey, 1f)
    val active by remember(lines, clock) { derivedStateOf {
        val hit = lines.binarySearchBy(clock.positionMs()) { it.time }
        if (hit < 0) -hit - 2 else hit
    } }
    val scroll = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val lead = maxHeight * .31f
        LaunchedEffect(active, reduced, lead) {
            val target = active.coerceAtLeast(0)
            if (reduced || kotlin.math.abs(scroll.firstVisibleItemIndex - target) > 5) scroll.scrollToItem(target)
            else scroll.animateScrollToItem(target)
        }
        LazyColumn(Modifier.fillMaxSize(), state = scroll,
            contentPadding = PaddingValues(top = lead, bottom = maxHeight * .63f)) {
            items(lines.size) { index ->
                val line = lines[index]
                val focused = active == index
                val emphasis by animateFloatAsState(if (focused) 1f else 0f,
                    if (reduced) snap() else tween(410, easing = FastOutSlowInEasing), label = "line")
                val size = (if (wide) 27f else 36f) * scale
                val right = index % 4 == 2
                Text(line.text, fontSize = size.sp, lineHeight = (size * 1.08f).sp,
                    fontWeight = FontWeight.Black, letterSpacing = (-.8).sp,
                    textAlign = if (right) TextAlign.End else TextAlign.Start,
                    color = if (focused && index % 3 == 1) accent else Color.White,
                    modifier = Modifier.fillMaxWidth().clickable { seek(line.time) }.padding(vertical = 9.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(if (right) 1f else 0f, .5f)
                            scaleX = .79f + emphasis * .21f
                            scaleY = scaleX
                            alpha = .33f + .67f * emphasis
                            rotationZ = if (!reduced && focused) (1f - emphasis) * (if (right) 4 else -4) else 0f
                        }.then(if (!reduced && !focused) Modifier.blur(1.3.dp) else Modifier))
            }
        }
    }
}

private fun stamp(ms: Long): String = String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60)

@Composable
private fun KineticWave(id: String?, clock: LivePosition, duration: Long, accent: Color, live: Boolean, wide: Boolean) {
    val connection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val storage = remember { context.getSharedPreferences("playit.bookmarks", Context.MODE_PRIVATE) }
    var stamps by remember(id) { mutableStateOf(storage.getStringSet(id ?: "", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.sorted()) }
    var wave by remember(id) { mutableStateOf<TrackAnalysis?>(null) }
    LaunchedEffect(id, live) {
        if (!live || id == null) return@LaunchedEffect
        val item = connection.player.currentMediaItem?.takeIf { it.mediaId == id } ?: return@LaunchedEffect
        wave = withContext(Dispatchers.IO) { connection.cachedTrackAnalysis(id) }
        if (wave?.complete != true && (id.startsWith("LOCAL_") ||
                !context.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered)) {
            delay(1200)
            try {
                connection.analyzeTrackForMixIt(item)?.let { wave = it }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { /* stream unavailable */ }
        }
    }
    val points = remember(wave, duration) {
        val analysis = wave
        if (analysis == null || duration <= 1) null else FloatArray(92) {
            val start = it * duration / 92
            if (start > analysis.analyzedMs) 0f else analysis.waveformSlice(start, (it + 1) * duration / 92).first.coerceIn(0f, 1f)
        }
    }
    val seconds = rememberPlayedSeconds(clock)
    var drag by remember(id) { mutableStateOf<Float?>(null) }
    fun go(fraction: Float) = connection.seekTo((duration * fraction.coerceIn(0f,1f)).toLong())
    fun save(list: List<Long>) {
        if (id == null) return
        stamps = list.distinct().sorted()
        storage.edit().putStringSet(id, stamps.map { it.toString() }.toSet()).apply()
    }
    Canvas(Modifier.fillMaxWidth().height(if (wide) 24.dp else 42.dp)
        .semantics { contentDescription = "Seek"; setProgress { go(it); true }
            progressBarRangeInfo = ProgressBarRangeInfo((seconds * 1000f / duration).coerceIn(0f,1f), 0f..1f) }
        .pointerInput(duration, id) { detectTapGestures { go(it.x / size.width.coerceAtLeast(1)) } }
        .pointerInput(duration, id) { detectHorizontalDragGestures(
            onDragCancel = { drag = null }, onDragEnd = { drag?.let(::go); drag = null }
        ) { change, _ -> change.consume(); drag = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f,1f) } }) {
        val progress = drag ?: (clock.positionMs().toFloat() / duration).coerceIn(0f, 1f)
        if (points == null) {
            drawLine(Color.White.copy(.28f), Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx())
            drawLine(accent, Offset(0f, center.y), Offset(progress * size.width, center.y), 3.dp.toPx())
        } else points.forEachIndexed { i, v ->
            val x = (i + .5f) * size.width / points.size
            val h = 1.dp.toPx() + v * size.height * .39f
            drawLine(if (x <= progress * size.width) accent else Color.White.copy(.4f), Offset(x, center.y - h),
                Offset(x, center.y + h), size.width * .0065f, StrokeCap.Round)
        }
        stamps.forEach { drawCircle(Color.White, 3.dp.toPx(), Offset(it.toFloat() / duration * size.width, 4.dp.toPx())) }
        drawCircle(accent, 4.dp.toPx(), Offset(progress * size.width, center.y))
    }
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stamp(drag?.let { (duration * it).toLong() } ?: seconds * 1000), fontSize = 12.sp, color = Color.White)
        Row(Modifier.weight(1f).padding(horizontal = 10.dp).horizontalScroll(rememberScrollState())) {
            Text("+ Mark", fontSize = 13.sp, color = accent, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { save(stamps + clock.positionMs().coerceIn(0L,duration)) }.padding(horizontal = 6.dp))
            stamps.forEach { mark ->
                Text(stamp(mark), modifier = Modifier.clickable { connection.seekTo(mark) }.padding(start = 10.dp), fontSize = 12.sp, color = Color.White)
                Text(" × ", modifier = Modifier.clickable { save(stamps - mark) }, color = Color.White.copy(.68f))
            }
        }
        Text(stamp(duration), fontSize = 12.sp, color = Color.White)
    }
}

@Composable
private fun CanvasLayer(path: String, live: Boolean, playing: Boolean) {
    val context = LocalContext.current
    val uri = remember(path) { Uri.parse(path) }
    val video = remember(uri) { runCatching { context.contentResolver.getType(uri)?.startsWith("video/") }.getOrNull() == true }
    if (!video) {
        AsyncImage(uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else if (live) {
        val texture = remember(context) { TextureView(context) }
        AndroidView({ texture }, Modifier.fillMaxSize())
        val currentPlaying by rememberUpdatedState(playing)
        LifecycleResumeEffect(uri, texture) {
            val loop = ExoPlayer.Builder(context).build().apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                repeatMode = Player.REPEAT_MODE_ONE
                setVideoTextureView(texture)
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                        if (videoSize.height <= 0 || texture.height <= 0 || texture.width <= 0) return
                        val ratio = videoSize.width.toFloat() / videoSize.height * texture.height / texture.width
                        if (ratio > 0f) texture.setTransform(android.graphics.Matrix().apply {
                            setScale(maxOf(1f, ratio), maxOf(1f, 1f / ratio), texture.width / 2f, texture.height / 2f)
                        })
                    }
                })
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
                playWhenReady = currentPlaying
            }
            texture.tag = loop
            onPauseOrDispose { texture.tag = null; loop.release() }
        }
        SideEffect { (texture.tag as? ExoPlayer)?.playWhenReady = playing }
    }
}
