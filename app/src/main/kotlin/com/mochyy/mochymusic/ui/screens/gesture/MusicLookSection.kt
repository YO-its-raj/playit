package com.mochyy.mochymusic.ui.screens.gesture

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.*
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.theme.*
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.launch

private val swatches = listOf(0xFF1ED760, 0xFFFF4961, 0xFFE0E0E0, 0xFFFFBC47, 0xFF4BD9D0, 0xFF77ABFF, 0xFFB49AFF).map { Color(it) }

private val MusicPreset.titleId: Int get() = when (this) {
    MusicPreset.TUBE -> R.string.music_look_tube
    MusicPreset.GREEN -> R.string.music_look_green
    MusicPreset.ROSE -> R.string.music_look_rose
    MusicPreset.MOCHY -> R.string.music_look_mochy
}

@Composable
internal fun MusicLookSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalMusicLook.current
    val (labels, setLabels) = rememberPreference(LabelledTabsKey, look.labels)
    val (tint, setTint) = rememberPreference(ColorPlayKey, false)
    val (_, setRows) = rememberPreference(QuickRowsKey, look.rows)
    val (_, setAccent) = rememberPreference(MusicAccentKey, look.accent.toArgb())
    val home by rememberEnumPreference(HomeStyleKey, HomeStyle.HOP_IN)
    var editColor by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Color(0xFF151517), RoundedCornerShape(24.dp)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.music_look_title), color = Color.White, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(enabled = ActiveSkin.theme == null, onClick = {
                editColor = false
                scope.launch { context.selectMusicLook(look.preset, reset = true) }
            }) {
                Text(stringResource(R.string.reset), color = Color.White)
            }
        }
        if (ActiveSkin.theme != null) {
            Text(stringResource(R.string.music_look_module), color = Color.LightGray)
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicPreset.entries.forEach { preset ->
                val chosen = look.preset == preset
                val shape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier.weight(1f).clip(shape).background(Color(0xFF242427))
                        .border(if (chosen) 2.dp else 1.dp, if (chosen) preset.accent else Color(0xFF363639), shape)
                        .selectable(chosen, role = Role.RadioButton) {
                            if (!chosen) scope.launch { context.selectMusicLook(preset) }
                        }.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LookPreview(preset)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(preset.titleId), color = if (chosen) preset.accent else Color.White,
                        fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.music_look_player), fontWeight = FontWeight.SemiBold)
        val player by rememberEnumPreference(PlayerStyleKey, PlayerStyle.FLAGSHIP)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MusicPreset.entries.forEach { preset ->
                val chosen = player == PlayerStyle.FLAGSHIP && look.playerPreset == preset
                Box(Modifier.weight(1f).height(42.dp).clip(CircleShape)
                    .background(if (chosen) look.accent else Color(0xFF303033))
                    .selectable(chosen, role = Role.RadioButton) {
                        scope.launch { context.selectPlayerLook(preset) }
                    }, contentAlignment = Alignment.Center) {
                    Text(stringResource(preset.titleId), color = if (chosen) look.ink else Color.White,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
        PlayitOptions(player)
        Text(if (player != PlayerStyle.FLAGSHIP) player.displayName else stringResource(when (look.playerPreset) {
            MusicPreset.TUBE -> R.string.music_look_tube_detail
            MusicPreset.GREEN -> R.string.music_look_green_detail
            MusicPreset.ROSE -> R.string.music_look_rose_detail
            MusicPreset.MOCHY -> R.string.music_look_mochy_detail
        }), color = Color.LightGray, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.music_look_accent), fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { editColor = !editColor }) {
                Text("#%06X".format(look.accent.toArgb() and 0xffffff), color = look.highlight)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            swatches.forEach { color ->
                val hex = "#%06X".format(color.toArgb() and 0xffffff)
                val selected = color == look.accent
                Box(Modifier.size(42.dp).clip(CircleShape).semantics { contentDescription = hex }
                    .selectable(selected, role = Role.RadioButton) { setAccent(color.toArgb()) }
                    .padding(3.dp).border(2.dp, if (selected) Color.White else Color.Transparent, CircleShape)
                    .padding(5.dp).background(color, CircleShape))
            }
        }
        if (editColor) {
            var hex by rememberSaveable(look.accent) { mutableStateOf("%06X".format(look.accent.toArgb() and 0xffffff)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = hex, onValueChange = { hex = it.filter { ch -> ch in "0123456789abcdefABCDEF" }.take(6) },
                    singleLine = true, label = { Text(stringResource(R.string.music_look_custom)) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(enabled = hex.length == 6, onClick = {
                    setAccent(hex.toInt(16) or 0xFF000000.toInt())
                    editColor = false
                }) { Text(stringResource(R.string.music_look_apply), color = if (hex.length == 6) Color.White else Color.Gray) }
            }
        }
        StyleSwitch(stringResource(R.string.music_look_labels), labels, setLabels)
        val transport by rememberEnumPreference(FlagshipTransportLayoutKey, FlagshipTransportLayout.THREE)
        if (player == PlayerStyle.FLAGSHIP && transport != FlagshipTransportLayout.THREE) {
            StyleSwitch(stringResource(R.string.music_look_play), tint, setTint)
        }
        if (home == HomeStyle.HOP_IN) {
            Text(stringResource(R.string.music_look_rows), fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                for (i in 1..4) {
                    val active = look.rows == i
                    Box(Modifier.weight(1f).height(42.dp).clip(CircleShape)
                        .background(if (active) look.accent else Color(0xFF303033))
                        .selectable(active, role = Role.RadioButton) { setRows(i) }, contentAlignment = Alignment.Center) {
                        Text(i.toString(), color = if (active) look.ink else Color.White)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.music_look_author), color = look.highlight,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(stringResource(R.string.music_look_origin), color = Color.LightGray, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun StyleSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 8.dp), fontSize = 14.sp)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun LookPreview(preset: MusicPreset) {
    Canvas(Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
        val w = size.width
        val h = size.height
        val c = preset.accent
        val radius = CornerRadius(3.dp.toPx())
        fun tile(x: Float, y: Float, width: Float, height: Float, color: Color) {
            drawRoundRect(color, Offset(x * w, y * h), Size(width * w, height * h), radius)
        }
        when (preset) {
            MusicPreset.TUBE -> {
                drawCircle(c, .075f * w, Offset(.15f * w, .13f * h))
                tile(.29f, .11f, .46f, .06f, Color.White)
                repeat(4) {
                    val y = .28f + it * .17f
                    tile(.08f,y,.18f,.13f, if (it == 2) c else Color(0xFF705459))
                    tile(.3f,y+.02f,.56f,.038f,Color.White)
                    tile(.3f,y+.08f,.36f,.025f,Color.Gray)
                }
            }
            MusicPreset.GREEN -> {
                tile(.07f, .08f, .24f, .08f, c)
                tile(.36f, .08f, .32f, .08f, Color.DarkGray)
                repeat(6) {
                    val x = .07f + it % 2 * .45f
                    val y = .23f + it / 2 * .15f
                    tile(x, y, .4f, .115f, Color(0xFF323232))
                    tile(x, y, .13f, .115f, swatches[(it + 1) % 7])
                }
                tile(.07f, .73f, .86f, .14f, Color(0xFF23513B))
                drawCircle(c, 3.dp.toPx(), Offset(.82f * w, .8f * h))
            }
            MusicPreset.ROSE -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF9A3A59), Color(0xFF2B1125))))
                tile(.18f, .1f, .64f, .48f, c)
                drawCircle(Color(0xFF722642), .15f * w, Offset(.5f * w, .34f * h))
                tile(.18f, .65f, .64f, .025f, Color.LightGray)
                repeat(3) { drawCircle(Color.White, if (it == 1) 5.dp.toPx() else 2.dp.toPx(), Offset((.28f + .22f * it) * w, .82f * h)) }
            }
            MusicPreset.MOCHY -> {
                drawRect(Brush.linearGradient(listOf(Color(0xFF8173CF), Color(0xFF262045), Color.Black)))
                tile(.1f, .38f, .55f, .07f, Color.White)
                tile(.1f, .51f, .34f, .04f, Color.LightGray)
                tile(.08f, .73f, .84f, .16f, Color(0xFF514964))
                repeat(4) { drawCircle(c, 2.dp.toPx(), Offset((.2f + .2f * it) * w, .81f * h)) }
            }
        }
    }
}
