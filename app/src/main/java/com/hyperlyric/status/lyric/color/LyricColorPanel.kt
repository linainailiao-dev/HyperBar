package com.hyperlyric.status.lyric.color

import android.graphics.Color as Argb
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.common.ui.ColorPickerDialog
import com.hyperlyric.status.common.ui.colorHex
import com.hyperlyric.status.common.ui.pickerSpectrum
import com.hyperlyric.status.lyric.model.LyricColors
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.renderer.LyricLayerView

private enum class Channel(val title: String, val initial: Int) {
    MAIN("主歌词 / 已唱", 0xFF3176EE.toInt()),
    UNSUNG("未唱部分", 0xFF9098A9.toInt()),
    TRANSLATION("翻译", 0xFF9385DB.toInt());

    fun value(c: LyricColors) = when (this) {
        MAIN -> c.main
        UNSUNG -> c.unsung
        TRANSLATION -> c.translation
    }

    fun replace(c: LyricColors, color: Int?) = when (this) {
        MAIN -> c.copy(main = color)
        UNSUNG -> c.copy(unsung = color)
        TRANSLATION -> c.copy(translation = color)
    }
}

@Composable
internal fun LyricColorPanel(config: LyricConfig, onChange: (LyricColors) -> Unit) {
    val colors = config.lyricColors
    val automatic = colors == LyricColors()
    var editing by rememberSaveable { mutableStateOf<Channel?>(null) }
    SectionCard("歌词颜色", if (automatic) "自动配色" else "自定义") {
        Channel.entries.forEach { channel ->
            val color = channel.value(colors)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable { editing = channel }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val dot = Modifier.size(26.dp).clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                Box(if (color == null) dot.background(Brush.linearGradient(pickerSpectrum)) else dot.background(Color(color)))
                Text(channel.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(color?.let { "#" + colorHex(it) } ?: "自动", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        if (!automatic) {
            TextButton(onClick = { onChange(LyricColors()) }) { Text("全部恢复自动配色") }
        }
    }
    editing?.let { channel ->
        ColorDialog(config, channel, onDismiss = { editing = null }) { color ->
            onChange(channel.replace(colors, color))
            editing = null
        }
    }
}

@Composable
private fun ColorDialog(config: LyricConfig, channel: Channel, onDismiss: () -> Unit, onApply: (Int?) -> Unit) {
    val initial = channel.value(config.lyricColors) ?: when (channel) {
        Channel.MAIN -> config.animationMode.accent3d ?: channel.initial
        else -> channel.initial
    }
    ColorPickerDialog(channel.title + "颜色", initial, onDismiss, onApply) { selected ->
        val preview = config.copy(lyricColors = channel.replace(config.lyricColors, selected),
            karaokeEnabled = true, showTranslation = true, infiniteMarquee = false)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
            for (dark in listOf(true, false)) {
                Box(Modifier.weight(1f).background(if (dark) Color(0xFF191C24) else Color(0xFFF4F5F8))
                    .padding(horizontal = 10.dp, vertical = 12.dp)) {
                    AndroidView(
                        factory = { LyricLayerView(it) },
                        modifier = Modifier.fillMaxWidth(),
                        update = { lyrics ->
                            lyrics.applyConfig(preview, null)
                            lyrics.setTintColor(if (dark) Argb.WHITE else Argb.BLACK)
                            lyrics.setContent("星光落在窗前", "Starlight", true, 4000L, false)
                            lyrics.setLineProgress(0.5f, true)
                        }
                    )
                }
            }
        }
    }
}
