package com.mochyy.mochymusic.ui.screens.gesture

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.mochyy.mochymusic.MainActivity
import com.mochyy.mochymusic.constants.*
import com.mochyy.mochymusic.ui.theme.*
import com.mochyy.mochymusic.utils.*
import kotlinx.coroutines.*

@Composable
internal fun PlayitOptions(player: PlayerStyle) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalMusicLook.current
    val (glass, setGlass) = rememberPreference(GlassKey, true)
    val (reduce, setReduce) = rememberPreference(ReduceKey, false)
    val (scale, setScale) = rememberPreference(KineticSizeKey, 1f)
    val (wall, setWall) = rememberPreference(WallKey, "")
    val (buffer, setBuffer) = rememberPreference(BufferCardsKey, true)
    val (_, setPlayer) = rememberEnumPreference(PlayerStyleKey, PlayerStyle.FLAGSHIP)
    val kinetic = player == PlayerStyle.KINETIC
    val shape = RoundedCornerShape(20.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)
        .background(Brush.linearGradient(listOf(Color(0xFF382446), Color(0xFF132733), look.accent.copy(.23f))), shape)
        .border(1.dp, if (kinetic) look.highlight else Color.White.copy(.19f), shape)
        .clickable { setPlayer(PlayerStyle.KINETIC) }.padding(15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Kinetic Lyrics", fontWeight = FontWeight.Black, color = Color.White, fontSize = 21.sp, letterSpacing = (-.7).sp)
            Text("Synced type · waveform · bookmarks", fontSize = 12.sp, color = Color.White.copy(.79f))
        }
        RadioButton(kinetic, onClick = null)
    }
    StyleSwitch("Liquid Glass", glass, setGlass)
    StyleSwitch("Save battery in Kinetic and mini player", reduce, setReduce)
    if (kinetic) {
        Text("Lyric size  " + (scale * 100).toInt() + "%", fontWeight = FontWeight.SemiBold)
        Slider(scale, onValueChange = setScale, valueRange = .65f..1.35f)
        val select = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (wall.isNotEmpty() && wall != uri.toString()) runCatching {
                        ctx.contentResolver.releasePersistableUriPermission(Uri.parse(wall), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    setWall(uri.toString())
                }.onFailure { Toast.makeText(ctx, "Choose a file saved on this device", Toast.LENGTH_SHORT).show() }
            }
        }
        Row {
            TextButton(onClick = { select.launch(arrayOf("image/*", "video/mp4", "video/webm")) }) { Text("Image or looping video") }
            if (wall.isNotEmpty()) TextButton(onClick = {
                runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(wall), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                setWall("")
            }) { Text("Clear") }
        }
        Text("Waves are analysed for local files and on unmetered connections. Battery saver turns off video and new scans.", fontSize = 12.sp, color = Color.LightGray, lineHeight = 16.sp)
    }
    StyleSwitch("Preload Home shortcuts on Wi-Fi", buffer, setBuffer)
    val icon = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val added = runCatching {
                val bitmap = withContext(Dispatchers.IO) {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 512)
                        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                    options.inJustDecodeBounds = false
                    val raw = requireNotNull(ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
                    val side = minOf(raw.width, raw.height)
                    android.graphics.Bitmap.createBitmap(raw, (raw.width - side)/2, (raw.height - side)/2, side, side)
                }
                val shortcut = ShortcutInfoCompat.Builder(ctx, "playit-photo").setShortLabel("Playit")
                    .setIcon(IconCompat.createWithBitmap(bitmap))
                    .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                    .build()
                ShortcutManagerCompat.requestPinShortcut(ctx, shortcut, null)
            }.getOrDefault(false)
            if (!added) Toast.makeText(ctx, "Could not pin shortcut on this launcher", Toast.LENGTH_SHORT).show()
        }
    }
    if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) {
        TextButton(onClick = { icon.launch("image/*") }) { Text("Pin Playit with a photo icon") }
    }
}
