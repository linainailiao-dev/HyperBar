package com.hyperlyric.status.combinedstatus.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.combinedstatus.model.*
import com.hyperlyric.status.combinedstatus.renderer.CombinedStatusDrawable
import com.hyperlyric.status.combinedstatus.renderer.DuoChargeSweep
import com.hyperlyric.status.common.ui.Md3Switch
import kotlin.math.roundToInt

internal enum class PreviewScene(val title: String, val sample: StatusSnapshot) {
    NORMAL("日常", StatusSnapshot(62, radio = RadioState(4, 3, 2))),
    CHARGING("充电", StatusSnapshot(85, charging = true, radio = RadioState(3, 4, 3))),
    LOW("低电量", StatusSnapshot(14, radio = RadioState(2, 2, 1))),
    SAVER("省电", StatusSnapshot(38, saver = true, radio = RadioState(3, 4, 2))),
    CELL("5GA", StatusSnapshot(76, radio = RadioState(null, 3, 2, network = "5GA"))),
    HOTSPOT("热点", StatusSnapshot(68, radio = RadioState(4, 3, 2, wifiHotspot = true)))
}

/** The real-size, large and quick-edit previews share one clock, not three timers. */
@Composable
internal fun previewClock(seconds: Boolean): State<String> {
    val context = androidx.compose.ui.platform.LocalContext.current
    return produceState("19:41", seconds, context) {
        if (!seconds) {
            value = "19:41"
            return@produceState
        }
        val pattern = if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm:ss" else "h:mm:ss"
        while (true) {
            value = android.text.format.DateFormat.format(pattern, System.currentTimeMillis()).toString()
            kotlinx.coroutines.delay(1000L - System.currentTimeMillis() % 1000L)
        }
    }
}

/** Sample the same sweep once for all preview sizes. Only the canvas reads the value. */
@Composable
internal fun previewCharge(active: Boolean): State<Float>? {
    if (!active || !android.animation.ValueAnimator.areAnimatorsEnabled()) return null
    return produceState(0f) {
        val sweep = DuoChargeSweep(withFrameMillis { it })
        while (true) {
            val delay = withFrameMillis { sweep.advance(it) }
            value = sweep.phase
            kotlinx.coroutines.delay(delay)
        }
    }
}

@Composable
internal fun StatusIcon(
    config: CombinedStatusConfig, sample: StatusSnapshot, color: Color, height: Dp,
    clock: State<String>, chargePhase: State<Float>? = null
) {
    val drawable = remember { CombinedStatusDrawable() }
    val target = config.collapseTarget
    val collapse = key(config.style, target != null) {
        animateFloatAsState(if (target == true) 1f else 0f,
            animationSpec = tween(CombinedStatusDrawable.DROP_MS), label = "布局收合")
    }
    val numberReveal = if (config.isDuo) {
        animateFloatAsState(if (config.active.numbers) 1f else 0f,
            animationSpec = tween(CombinedStatusDrawable.DROP_MS), label = "电量数字")
    } else null
    val power = if (config.isDuo) {
        val targetCharge = sample.duoCharge(config.active)
        animateOffsetAsState(Offset(targetCharge.color, targetCharge.bolt),
            animationSpec = tween(CombinedStatusDrawable.DROP_MS), label = "充电与闪电")
    } else null
    val linkReveal = if (config.isDuo) {
        val link = sample.radio.duoLink
        animateOffsetAsState(Offset(link.fan, link.hotspot),
            animationSpec = tween(CombinedStatusDrawable.DROP_MS), label = "蜂窝与无线网络")
    } else null
    val aspect = CombinedStatusDrawable.aspectFor(config, sample.radio)
    Canvas(Modifier.size(height * aspect, height)) {
        drawable.update(config, sample, color.toArgb(), if (config.showTime) clock.value else "",
            collapse.value, numberProgress = numberReveal?.value ?: 0f,
            fanProgress = linkReveal?.value?.x ?: 0f, hotspotProgress = linkReveal?.value?.y ?: 0f,
            chargeProgress = power?.value?.x ?: 0f, boltProgress = power?.value?.y ?: 0f)
        if (config.isDuo && chargePhase != null) drawable.chargePhase = chargePhase.value
        else if (sample.charging || power?.value?.x == 0f) drawable.chargePhase = 0f
        drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
        drawable.draw(drawContext.canvas.nativeCanvas)
    }
}

@Composable
internal fun CombinedStatusTile(config: CombinedStatusConfig, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .65f)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                val tileAspect = CombinedStatusDrawable.aspectFor(config, PreviewScene.NORMAL.sample.radio)
                val iconHeight = minOf(28.dp / config.maxVerticalScale, 64.dp / tileAspect)
                StatusIcon(config, PreviewScene.NORMAL.sample, MaterialTheme.colorScheme.onSecondaryContainer, iconHeight, previewClock(config.showSeconds))
            }
            Column(Modifier.weight(1f)) {
                Text("状态栏三合一", style = MaterialTheme.typography.titleSmall)
                Text(if (config.enabled) (if (config.isDuo) config.ringStyle.label else config.style.label) + " · " + config.active.heightDp + " dp" else "电量、Wi-Fi 和蜂窝信号",
                    style = MaterialTheme.typography.bodySmall)
            }
            Md3Switch(config.enabled, onToggle)
        }
    }
}

@Composable
internal fun StatusPreview(
    config: CombinedStatusConfig, sample: StatusSnapshot, clock: State<String>, chargePhase: State<Float>?
) {
    var light by rememberSaveable { mutableStateOf(false) }
    val ink = if (light) Color(0xFF14171C) else Color.White
    Column(Modifier.fillMaxWidth().background(if (light) Color(0xFFF1F3FA) else Color(0xFF171B25), RoundedCornerShape(22.dp))
        .clickable { light = !light }.padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            if (config.showTime) Spacer(Modifier.width(1.dp)) else Text("19:41", color = ink, fontSize = 15.sp)
            StatusIcon(config, sample, ink, config.active.heightDp.dp, clock, chargePhase)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(94.dp), contentAlignment = Alignment.Center) {
            val previewAspect = CombinedStatusDrawable.aspectFor(config, sample.radio)
            val zoomedHeight = minOf(
                (config.active.heightDp * 3.5f).dp,
                (maxWidth - 8.dp) / previewAspect,
                84.dp / config.maxVerticalScale
            )
            StatusIcon(config, sample, ink, zoomedHeight, clock, chargePhase)
        }
        Text("上方为实际大小 · 点击切换深浅背景", color = ink.copy(alpha = .7f), style = MaterialTheme.typography.labelMedium)
    }
}
