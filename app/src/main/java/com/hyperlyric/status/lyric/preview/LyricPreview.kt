package com.hyperlyric.status.lyric.preview

import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.hyperlyric.status.common.ui.SectionCard
import com.hyperlyric.status.lyric.island.IslandAvoidanceMode
import com.hyperlyric.status.lyric.model.LyricConfig
import com.hyperlyric.status.lyric.renderer.BilingualLyricView

internal enum class PreviewWallpaper(val label: String, val darkText: Boolean) {
    DARK("深色壁纸", false),
    LIGHT("浅色反色", true),
    CRIMSON("音乐深红", false)
}

@Composable
internal fun InteractiveStatusBarPreviewCard(
    config: LyricConfig,
    songIndex: Int,
    lineIndex: Int,
    playing: Boolean,
    karaokeProgress: Float,
    charProgress: Float,
    wallpaper: PreviewWallpaper,
    islandShowing: Boolean,
    onSelectSong: (Int) -> Unit,
    onSelectWallpaper: (PreviewWallpaper) -> Unit,
    onToggleIsland: () -> Unit,
    onPrevLine: () -> Unit,
    onTogglePlay: () -> Unit,
    onNextLine: () -> Unit
) {
    val track = DemoTracks.tracks[songIndex]
    val line = track.lines[lineIndex % track.lines.size]
    val hiddenByIsland = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.HIDE
    val showLyric = config.enabled && playing && !hiddenByIsland

    val bgBrush = when (wallpaper) {
        PreviewWallpaper.DARK -> Brush.horizontalGradient(listOf(Color(0xFF121A30), Color(0xFF1E2948), Color(0xFF101524)))
        PreviewWallpaper.LIGHT -> Brush.horizontalGradient(listOf(Color(0xFFE7EFFA), Color(0xFFF4ECDF), Color(0xFFE3ECFA)))
        PreviewWallpaper.CRIMSON -> Brush.horizontalGradient(listOf(Color(0xFF28161E), Color(0xFF3A1D29), Color(0xFF1A1116)))
    }
    val fgColor = if (wallpaper.darkText) Color(0xFF14171F) else Color.White
    val fgColorInt = if (wallpaper.darkText) AndroidColor.rgb(20, 23, 31) else AndroidColor.WHITE

    SectionCard(title = "原生视图实时预览", badge = "同款渲染器") {
        // Simulated HyperOS 4 Status Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bgBrush)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp)
        ) {
            // Left container (Clock / Native BilingualLyricView)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(if (islandShowing) 0.37f else 0.46f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!showLyric || !config.hideClock) {
                    Text(
                        text = "01:08",
                        color = fgColor,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }

                AndroidView(
                    factory = { ctx ->
                        BilingualLyricView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                Gravity.CENTER_VERTICAL
                            )
                        }
                    },
                    update = { view ->
                        val previewAccent = when (songIndex % 3) {
                            0 -> 0xFFFACC15.toInt()
                            1 -> 0xFF38BDF8.toInt()
                            else -> 0xFFFF7B54.toInt()
                        }
                        view.visibility = if (showLyric) View.VISIBLE else View.GONE
                        view.setTintColor(fgColorInt)
                        view.setMediaVisuals(null, previewAccent)
                        view.setPlaybackActive(playing && showLyric)
                        view.setIslandConstraint(active = islandShowing && config.islandAvoidanceMode == IslandAvoidanceMode.SHRINK)
                        view.applyConfig(config)
                        view.setTrackLinesForVerticalMode(track.lines, lineIndex)
                        if (showLyric) {
                            view.updateLyricLine(
                                main = line.main,
                                sub = line.sub,
                                durationMs = line.durationMs,
                                animate = true,
                                lineIndex = lineIndex,
                                isTimed = true
                            )
                            view.updateLineProgress(karaokeProgress, isTimed = true, charProgress = charProgress)
                        }
                    },
                    modifier = Modifier.height(40.dp)
                )
            }

            // Center punch hole / HyperIsland pill
            Box(modifier = Modifier.align(Alignment.Center)) {
                if (islandShowing) {
                    Row(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0xEB0C0E13))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(99.dp))
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4D8DFF))
                        )
                        Text("02:14", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF07080B))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                    )
                }
            }

            // Right system status indicators
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("5G", color = fgColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .border(1.dp, fgColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text("86", color = fgColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Song + Wallpaper + Island quick switches
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("日+中", "英+中", "韩+中").forEachIndexed { idx, label ->
                FilterChip(
                    selected = songIndex == idx,
                    onClick = { onSelectSong(idx) },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = islandShowing,
                onClick = onToggleIsland,
                label = { Text("模拟超级岛", fontSize = 11.sp) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PreviewWallpaper.entries.forEach { wp ->
                FilterChip(
                    selected = wallpaper == wp,
                    onClick = { onSelectWallpaper(wp) },
                    label = { Text(wp.label, fontSize = 11.sp) }
                )
            }
        }

        // Playback controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onPrevLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("上一句", fontSize = 12.sp)
            }
            Button(onClick = onTogglePlay, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (playing) "暂停(恢复时钟)" else "播放(隐藏时钟)", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onNextLine, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("下一句", fontSize = 12.sp)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}
