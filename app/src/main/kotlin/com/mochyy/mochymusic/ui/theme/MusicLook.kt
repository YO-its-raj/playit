package com.mochyy.mochymusic.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mochyy.mochymusic.constants.*
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.utils.dataStore
import com.mochyy.mochymusic.utils.get
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference

internal enum class MusicPreset(val accent: Color) {
    GREEN(Color(0xFF1ED760)),
    ROSE(Color(0xFFFF4961)),
    TUBE(Color(0xFFFF2444)),
    MOCHY(Color(0xFFE0E0E0)),
}

internal val GlassKey = booleanPreferencesKey("playit.glass")
internal val ReduceKey = booleanPreferencesKey("playit.conserve")
internal val KineticSizeKey = floatPreferencesKey("playit.typeScale")
internal val WallKey = stringPreferencesKey("playit.backdrop")
internal val BufferCardsKey = booleanPreferencesKey("playit.previewCache")
internal val MusicPresetKey = stringPreferencesKey("musicPreset")
internal val PlayerPresetKey = stringPreferencesKey("musicPlayerPreset")
internal val MusicAccentKey = intPreferencesKey("musicAccent")
internal val LabelledTabsKey = booleanPreferencesKey("musicLabelledTabs")
internal val QuickRowsKey = intPreferencesKey("musicQuickRows")
internal val ColorPlayKey = booleanPreferencesKey("musicColorPlay")

@Immutable
internal data class MusicLook(
    val preset: MusicPreset = MusicPreset.MOCHY,
    val accent: Color = preset.accent,
    val labels: Boolean = false,
    val rows: Int = 2,
    val colorPlay: Boolean = false,
    val playerPreset: MusicPreset = preset,
) {
    val tube get() = preset == MusicPreset.TUBE
    val tubePlayer get() = playerPreset == MusicPreset.TUBE
    val green get() = preset == MusicPreset.GREEN || tube
    val greenPlayer get() = playerPreset == MusicPreset.GREEN || tubePlayer
    val stock get() = preset == MusicPreset.MOCHY
    val ink get() = if (accent.luminance() > 0.179f) Color.Black else Color.White
    // A dark custom fill is fine on a button, but needs a lighter shade for text on black.
    val highlight = if (accent.luminance() < 0.23f) lerp(accent, Color.White, 0.55f) else accent
}

internal val LocalMusicLook = staticCompositionLocalOf { MusicLook() }

@Composable
internal fun currentMusicLook(): MusicLook {
    val preset by rememberEnumPreference(MusicPresetKey, MusicPreset.GREEN)
    val accent by rememberPreference(MusicAccentKey, preset.accent.toArgb())
    val labels by rememberPreference(LabelledTabsKey, preset != MusicPreset.MOCHY)
    val rows by rememberPreference(QuickRowsKey, if (preset == MusicPreset.GREEN) 4 else 2)
    val play by rememberPreference(ColorPlayKey, false)
    val player by rememberEnumPreference(PlayerPresetKey, preset)
    // Installed look modules keep control of their own palette and navigation.
    return if (ActiveSkin.theme != null) MusicLook()
    else MusicLook(preset, Color(accent), labels, rows.coerceIn(1, 4), play, player)
}

private fun MutablePreferences.useLook(preset: MusicPreset) {
    val green = preset == MusicPreset.GREEN || preset == MusicPreset.TUBE
    val rose = preset == MusicPreset.ROSE
    this[MusicPresetKey] = preset.name
    this[MusicAccentKey] = preset.accent.toArgb()
    this[LabelledTabsKey] = preset != MusicPreset.MOCHY
    this[QuickRowsKey] = if (green) 4 else 2
    this[ColorPlayKey] = false
    this[HomeStyleKey] = when (preset) {
        MusicPreset.GREEN, MusicPreset.TUBE -> HomeStyle.HOP_IN
        MusicPreset.ROSE -> HomeStyle.LISTEN_NOW
        MusicPreset.MOCHY -> HomeStyle.MOCHYY
    }.name
    this[PlaylistStyleKey] = (if (green) PlaylistStyle.CLASSIC else PlaylistStyle.FLOW).name
    this[ThumbnailCornerRadiusKey] = if (green) 5f else if (rose) 14f else 25f
    usePlayerLook(preset)
}

private fun MutablePreferences.usePlayerLook(preset: MusicPreset) {
    val green = preset == MusicPreset.GREEN || preset == MusicPreset.TUBE
    val rose = preset == MusicPreset.ROSE
    this[PlayerPresetKey] = preset.name
    this[PlayerStyleKey] = PlayerStyle.FLAGSHIP.name
    this[PlayerCoverStyleKey] = (if (green || rose) PlayerCoverStyle.SQUARED else DefaultPlayerCoverStyle).name
    this[FlagshipBackgroundStyleKey] = when (preset) {
        MusicPreset.TUBE -> PlayerBackgroundStyle.AMBIENT
        MusicPreset.GREEN -> PlayerBackgroundStyle.COVER_GRADIENT
        MusicPreset.ROSE -> PlayerBackgroundStyle.APPLE_MUSIC
        MusicPreset.MOCHY -> PlayerBackgroundStyle.AMBIENT
    }.name
    this[FlagshipTransportLayoutKey] = (if (green) FlagshipTransportLayout.QUEUE_REPEAT else FlagshipTransportLayout.THREE).name
    this[FlagshipBottomBarStyleKey] = (if (rose) PlayerBottomBarStyle.VOLUME else PlayerBottomBarStyle.STACK).name
}

internal suspend fun Context.selectPlayerLook(preset: MusicPreset) {
    dataStore.edit { it.usePlayerLook(preset) }
}

// Each preset remembers the user's edits to its layout, including changes made in the player editor.
private fun MutablePreferences.transferLook(preset: MusicPreset, saving: Boolean) {
    fun <T> copySetting(key: Preferences.Key<T>, makeKey: (String) -> Preferences.Key<T>) {
        val saved = makeKey("musicStyle.${preset.name}.${key.name}")
        if (saving) {
            val value = this[key]
            if (value == null) remove(saved) else this[saved] = value
        } else {
            this[saved]?.let { this[key] = it }
        }
    }
    copySetting(MusicAccentKey, ::intPreferencesKey)
    copySetting(QuickRowsKey, ::intPreferencesKey)
    copySetting(LabelledTabsKey, ::booleanPreferencesKey)
    copySetting(ColorPlayKey, ::booleanPreferencesKey)
    copySetting(ThumbnailCornerRadiusKey, ::floatPreferencesKey)
    listOf(
        HomeStyleKey, PlaylistStyleKey, PlayerPresetKey, PlayerStyleKey, PlayerCoverStyleKey,
        FlagshipBackgroundStyleKey, FlagshipTransportLayoutKey, FlagshipBottomBarStyleKey,
    ).forEach { copySetting(it, ::stringPreferencesKey) }
}

internal suspend fun Context.selectMusicLook(preset: MusicPreset, reset: Boolean = false) {
    dataStore.edit { prefs ->
        val active = MusicPreset.entries.firstOrNull { it.name == prefs[MusicPresetKey] }
        if (active != preset && active != null) prefs.transferLook(active, saving = true)
        prefs.useLook(preset)
        if (reset) prefs.transferLook(preset, saving = true)
        else if (active != null) prefs.transferLook(preset, saving = false)
    }
}

internal suspend fun Context.initializeMusicLook() {
    if (dataStore[MusicPresetKey] != null) return
    dataStore.edit {
        if (it[MusicPresetKey] == null) {
            if (it[HomeStyleKey] != null || it[PlayerStyleKey] != null || it[IsFirstRunKey] == false) {
                it[MusicPresetKey] = MusicPreset.MOCHY.name
            } else {
                it.useLook(MusicPreset.GREEN)
            }
        }
    }
}
