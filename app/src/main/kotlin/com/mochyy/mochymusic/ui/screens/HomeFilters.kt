package com.mochyy.mochymusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.theme.LocalMusicLook

internal enum class HomeFilter(val label: Int) {
    ALL(R.string.filter_all), MUSIC(R.string.music), PLAYLISTS(R.string.playlists),
    DISCOVER(R.string.music_look_more);

    fun includes(section: HomeSection): Boolean = when (this) {
        ALL -> true
        MUSIC -> section == HomeSection.History || section == HomeSection.RecentlyPlayed ||
            section == HomeSection.MostPlayed || section == HomeSection.DontForgetTheseSongs ||
            section == HomeSection.ArtistList || section == HomeSection.MusicVideos ||
            section == HomeSection.RecommendedForYou
        PLAYLISTS -> section == HomeSection.AccountPlaylists || section == HomeSection.FromTheCommunity
        DISCOVER -> section is HomeSection.Category || section is HomeSection.HomePageSection ||
            section == HomeSection.AllTimeHits || section == HomeSection.LiveShows ||
            section == HomeSection.RecommendedForYou
    }
}

@Composable
internal fun HomeFilters(
    filters: List<HomeFilter>,
    current: HomeFilter,
    onSelect: (HomeFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalMusicLook.current
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        filters.forEach { filter ->
            val active = current == filter
            Box(Modifier.heightIn(min = 44.dp).clip(CircleShape)
                .selectable(active, role = Role.Tab) { onSelect(filter) },
                contentAlignment = Alignment.Center) {
                Text(stringResource(filter.label), fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) look.ink else Color.White,
                    modifier = Modifier.background(if (active) look.accent else Color(0xFF2B2B2B), CircleShape)
                        .padding(horizontal = 15.dp, vertical = 8.dp))
            }
        }
    }
}
