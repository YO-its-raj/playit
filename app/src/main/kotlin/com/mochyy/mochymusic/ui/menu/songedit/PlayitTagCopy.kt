package com.mochyy.mochymusic.ui.menu.songedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.mochyy.mochymusic.LocalDatabase
import com.mochyy.mochymusic.songedit.CoverPick
import com.mochyy.mochymusic.songedit.PlayitId3
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun PlayitTagCopy(state: SongEditState) {
    val src = state.metadata.localUri?.let(Uri::parse) ?: return
    val context = LocalContext.current
    val db = LocalDatabase.current
    val scope = rememberCoroutineScope()
    val resolver = context.contentResolver
    var mp3 by remember(src) { mutableStateOf(false) }
    var genre by remember(src) { mutableStateOf("") }
    var busy by remember(src) { mutableStateOf(false) }
    LaunchedEffect(src) {
        genre = db.getSongById(state.songId)?.song?.genre.orEmpty()
        mp3 = withContext(Dispatchers.IO) {
            src.toString().endsWith(".mp3", true) || runCatching { resolver.getType(src) == "audio/mpeg" }.getOrDefault(false)
        }
    }
    if (!mp3) return
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")) { target ->
        if (target == null || target == src) return@rememberLauncherForActivityResult
        val pic = (state.cover as? CoverPick.Picture)?.uri
        val tags = mapOf("TIT2" to state.title, "TPE1" to state.artists.joinToString { it.name },
            "TALB" to state.album, "TCON" to genre)
        scope.launch {
            busy = true
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val artwork = pic?.let { uri ->
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                        opts.inSampleSize = 1
                        while (maxOf(opts.outHeight, opts.outWidth) / opts.inSampleSize > 1200) opts.inSampleSize *= 2
                        opts.inJustDecodeBounds = false
                        val bitmap = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) })
                        val bytes = ByteArrayOutputStream()
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 91, bytes))
                        bytes.toByteArray()
                    }
                    val original = if (src.scheme == null) java.io.File(src.toString()).inputStream() else resolver.openInputStream(src)
                    requireNotNull(original).use { input ->
                        requireNotNull(resolver.openOutputStream(target, "wt")).use { out -> PlayitId3.write(input, out, tags, artwork) }
                    }
                }
            }.isSuccess
            busy = false
            Toast.makeText(context, if (ok) "Tagged MP3 saved" else "Cannot copy this file. Standard ID3v2.3 and v2.4 MP3s are supported.", Toast.LENGTH_LONG).show()
        }
    }
    OutlinedTextField(genre, { genre = it.take(120) }, label = { Text("Genre for MP3 copy") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    TextButton(enabled = !busy, onClick = { create.launch(state.title.take(100) + " - Playit.mp3") }) {
        Text(if (busy) "Writing…" else "Save tagged MP3 copy with local cover")
    }
}
