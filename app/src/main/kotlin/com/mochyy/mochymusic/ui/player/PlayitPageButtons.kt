package com.mochyy.mochymusic.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.theme.LocalMusicLook

@Composable
internal fun BoxScope.PlayitPageButtons(top: Dp, lyrics: Boolean, queue: Boolean, onLyrics: () -> Unit, onQueue: () -> Unit) {
    val look = LocalMusicLook.current
    @Composable fun button(side: Alignment, selected: Boolean, label: String, tap: () -> Unit) {
        Box(Modifier.align(side).padding(start = 14.dp, end = 14.dp, top = top)
            .height(38.dp).widthIn(min = 72.dp, max = 104.dp).clip(CircleShape)
            .background(if (selected) look.accent else Color.Black.copy(.58f))
            .border(1.dp, Color.White.copy(.23f), CircleShape)
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = tap).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center) {
            Text(label, maxLines = 1, color = if (selected) look.ink else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
    button(Alignment.TopStart, lyrics, stringResource(R.string.lyrics), onLyrics)
    button(Alignment.TopEnd, queue, stringResource(R.string.queue), onQueue)
}

/** Keep the full tap surface above Android's Back and Home gesture region. */
@Composable
internal fun PlayitDock(pages: PlayerPageTransition, modifier: Modifier) {
    val tube = LocalMusicLook.current.tubePlayer
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(if (tube) 18.dp else 26.dp)
    Row(modifier.height(50.dp).fillMaxWidth().clip(shape)
        .background(Color.Black.copy(if (tube) .58f else .38f))
        .border(1.dp, Color.White.copy(.21f), shape),
        verticalAlignment = Alignment.CenterVertically) {
        val lyrics = stringResource(R.string.lyrics)
        val queue = stringResource(R.string.queue)
        val labels = if (tube) listOf("UP NEXT" to PlayerPage.QUEUE, lyrics.uppercase() to PlayerPage.LYRICS)
            else listOf(lyrics to PlayerPage.LYRICS, queue to PlayerPage.QUEUE)
        labels.forEachIndexed { index, (title, page) ->
            if (index == 1) Spacer(Modifier.size(width = 1.dp, height = 20.dp).background(Color.White.copy(.25f)))
            Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) {
                if (pages.page != page) pages.open(page)
            }, contentAlignment = Alignment.Center) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            }
        }
    }
}
