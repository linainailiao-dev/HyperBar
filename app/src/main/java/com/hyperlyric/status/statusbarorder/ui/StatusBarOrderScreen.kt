package com.hyperlyric.status.statusbarorder.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.statusbarorder.model.BarSide
import com.hyperlyric.status.statusbarorder.model.StatusBarItem
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderConfig
import com.hyperlyric.status.statusbarorder.model.StatusBarOrderPlanner
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Non-state holder so layout callbacks update hit-test rects without forcing recomposition. */
private class DragBoundsRegistry {
    var overlayOriginInRoot: Offset = Offset.Zero
    var overlayHeightPx: Float = 0f
    var leftZoneInRoot: Rect = Rect.Zero
    var rightZoneInRoot: Rect = Rect.Zero
    val itemRectsInRoot = HashMap<StatusBarItem, Rect>(StatusBarItem.entries.size)
    val handleRectsInRoot = HashMap<StatusBarItem, Rect>(StatusBarItem.entries.size)

    fun findHandleAt(rootPoint: Offset): StatusBarItem? {
        for ((item, rect) in handleRectsInRoot) {
            if (rect.inflate(8f).contains(rootPoint)) return item
        }
        return null
    }

    fun findItemAt(rootPoint: Offset): StatusBarItem? {
        for ((item, rect) in itemRectsInRoot) {
            if (rect.contains(rootPoint)) return item
        }
        return null
    }
}

@Composable
internal fun StatusBarOrderTile(
    config: StatusBarOrderConfig,
    showClockSeconds: Boolean = false,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val containerColor = if (config.enabled) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = if (config.enabled) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    val secSuffix = if (showClockSeconds) " · 时间显秒" else ""
    val subtitle = when {
        !config.enabled && showClockSeconds -> "时间显秒已开启 · 点击管理排序、时间与网络标映射"
        !config.enabled -> "拖拽排序 · 时间显秒/大小/偏移 · 网络标映射 · 跨挖孔排布"
        config.isDefault -> "已开启 · 当前为默认顺序$secSuffix"
        config.isOrderDefault && (config.hasClockCustomization || config.hasNetworkLabelMapping) -> {
            val parts = buildList {
                if (config.hasClockSizeScale) add("时间大小 ${config.clockSizeScale}%")
                if (config.hasClockOffset) add("时间偏移")
                if (config.hasNetworkLabelMapping) add("网络标映射")
            }.joinToString(" / ")
            "已开启 · $parts$secSuffix"
        }
        config.isCrossSide -> "已自定义 · 含左右跨挖孔排布$secSuffix"
        config.needsMobileSplit -> "已自定义 · 含信号与网络标独立排布$secSuffix"
        !config.isLeftDefault && !config.isRightDefault -> "已自定义左侧与右侧顺序$secSuffix"
        !config.isLeftDefault -> "已自定义左侧顺序$secSuffix"
        else -> "已自定义右侧顺序$secSuffix"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                OrderFeatureIcon(
                    accent = MaterialTheme.colorScheme.primary,
                    muted = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("状态栏排序", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Md3Switch(checked = config.enabled, onCheckedChange = onToggle)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatusBarOrderScreen(
    config: StatusBarOrderConfig,
    showClockSeconds: Boolean,
    combinedEnabled: Boolean,
    combinedStyle: CombinedStyle,
    connected: Boolean,
    onPreview: (StatusBarOrderConfig, Boolean) -> Unit,
    onUpdate: ((StatusBarOrderConfig) -> StatusBarOrderConfig) -> Unit,
    onSaveClockSettings: ((StatusBarOrderConfig) -> StatusBarOrderConfig, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val safeConfig = remember(config) { config.normalized() }
    val isIos26 = combinedEnabled && combinedStyle == CombinedStyle.IOS26
    val isMergedCompact = combinedEnabled && combinedStyle != CombinedStyle.IOS26

    val bounds = remember { DragBoundsRegistry() }
    val scrollState = rememberScrollState()
    val haptic = LocalHapticFeedback.current

    var draggedItem by remember { mutableStateOf<StatusBarItem?>(null) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    var dragGrabOffsetY by remember { mutableFloatStateOf(0f) }
    var dragCardHeightPx by remember { mutableFloatStateOf(0f) }
    var dragHoveredSide by remember { mutableStateOf<BarSide?>(null) }
    var workingConfig by remember { mutableStateOf(safeConfig) }
    var clockDialogInitial by remember { mutableStateOf<Pair<StatusBarOrderConfig, Boolean>?>(null) }
    var networkDialogInitial by remember { mutableStateOf<StatusBarOrderConfig?>(null) }

    LaunchedEffect(safeConfig) {
        if (draggedItem == null) workingConfig = safeConfig
    }

    val latestConfig by rememberUpdatedState(safeConfig)
    val latestShowClockSeconds by rememberUpdatedState(showClockSeconds)
    val latestOnPreview by rememberUpdatedState(onPreview)
    val latestOnUpdate by rememberUpdatedState(onUpdate)
    val displayConfig = workingConfig

    val overlayScale by animateFloatAsState(
        targetValue = if (draggedItem != null) 1.03f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "dragCardScale"
    )
    val overlayElevation by animateDpAsState(
        targetValue = if (draggedItem != null) 18.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "dragCardElevation"
    )

    fun badgeFor(item: StatusBarItem): String? = when {
        item == StatusBarItem.CLOCK -> formatClockRowBadge(displayConfig, showClockSeconds)
        item == StatusBarItem.NETWORK_TYPE -> formatNetworkLabelRowBadge(displayConfig)
        isMergedCompact && (item == StatusBarItem.MOBILE_SIGNAL || item == StatusBarItem.WIFI) -> "已整合进三合一"
        isIos26 && item == StatusBarItem.WIFI -> "随网络切换"
        else -> null
    }

    fun isMuted(item: StatusBarItem): Boolean =
        isMergedCompact && (item == StatusBarItem.MOBILE_SIGNAL || item == StatusBarItem.WIFI)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("状态栏排序", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { onUpdate { it.resetOrder() } },
                        enabled = !safeConfig.isDefault && draggedItem == null
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "恢复默认顺序")
                    }
                    Md3Switch(
                        checked = safeConfig.enabled,
                        onCheckedChange = { enabled -> onUpdate { it.copy(enabled = enabled) } },
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            LiveStatusHintBar(
                enabled = safeConfig.enabled,
                connected = connected,
                isDefault = displayConfig.isDefault,
                isDragging = draggedItem != null,
                onEnable = { onUpdate { it.copy(enabled = true) } }
            )

            // Single outer pointerInput host that never unmounts when a row crosses between boxes.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        bounds.overlayOriginInRoot = coords.positionInRoot()
                        bounds.overlayHeightPx = coords.size.height.toFloat()
                    }
                    .pointerInput(Unit) {
                        val touchSlop = viewConfiguration.touchSlop
                        val longPressMs = viewConfiguration.longPressTimeoutMillis
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val downRoot = bounds.overlayOriginInRoot + down.position
                            val hitHandle = bounds.findHandleAt(downRoot)
                            val hitRow = hitHandle ?: bounds.findItemAt(downRoot)
                            if (hitRow == null) return@awaitEachGesture

                            var startPos = down.position
                            var started = false

                            if (hitHandle != null) {
                                // Instant drag on grip handle once past touch slop; consume in Initial pass
                                // so verticalScroll never steals the gesture.
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                                    if (!change.pressed) return@awaitEachGesture
                                    if ((change.position - down.position).getDistance() > touchSlop) {
                                        change.consume()
                                        startPos = change.position
                                        started = true
                                        break
                                    }
                                }
                            } else {
                                // Long-press anywhere on a row to drag while leaving taps & scroll intact.
                                val endedEarly = withTimeoutOrNull(longPressMs) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                        if (!change.pressed) return@withTimeoutOrNull true
                                        if ((change.position - down.position).getDistance() > touchSlop) {
                                            return@withTimeoutOrNull true
                                        }
                                        startPos = change.position
                                    }
                                }
                                if (endedEarly != true) {
                                    started = true
                                }
                            }

                            if (!started) return@awaitEachGesture

                            val initialCfg = latestConfig
                            val rowRect = bounds.itemRectsInRoot[hitRow]
                            val cardH = rowRect?.height ?: 120f
                            val grabOffset = if (rowRect != null) {
                                (bounds.overlayOriginInRoot.y + startPos.y - rowRect.top).coerceIn(0f, cardH)
                            } else {
                                cardH * 0.5f
                            }

                            var curCfg = initialCfg
                            var curSide = curCfg.sideOf(hitRow)
                            var committed = false
                            var sentLivePreview = false

                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            workingConfig = curCfg
                            dragCardHeightPx = cardH
                            dragGrabOffsetY = grabOffset
                            dragPointerY = startPos.y
                            dragHoveredSide = curSide
                            draggedItem = hitRow

                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) {
                                        committed = true
                                        break
                                    }
                                    dragPointerY = change.position.y
                                    val cardCenterRootY = bounds.overlayOriginInRoot.y + dragPointerY - grabOffset + cardH * 0.5f
                                    val leftMids = curCfg.leftOrder.mapNotNull { other ->
                                        if (other == hitRow) null else bounds.itemRectsInRoot[other]?.center?.y
                                    }
                                    val rightMids = curCfg.rightOrder.mapNotNull { other ->
                                        if (other == hitRow) null else bounds.itemRectsInRoot[other]?.center?.y
                                    }
                                    val target = StatusBarOrderPlanner.resolveDropTarget(
                                        pointerY = cardCenterRootY,
                                        leftZoneTop = bounds.leftZoneInRoot.top,
                                        leftZoneBottom = bounds.leftZoneInRoot.bottom,
                                        rightZoneTop = bounds.rightZoneInRoot.top,
                                        rightZoneBottom = bounds.rightZoneInRoot.bottom,
                                        currentSide = curSide,
                                        leftOtherMidpointsY = leftMids,
                                        rightOtherMidpointsY = rightMids
                                    )
                                    curSide = target.side
                                    dragHoveredSide = target.side
                                    val nextCfg = curCfg.moveItemTo(hitRow, target.side, target.index)
                                    if (nextCfg != curCfg) {
                                        curCfg = nextCfg
                                        workingConfig = nextCfg
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (initialCfg.enabled) {
                                            sentLivePreview = true
                                            latestOnPreview(nextCfg, latestShowClockSeconds)
                                        }
                                    }
                                }
                            } finally {
                                val finalLeft = curCfg.leftOrder
                                val finalRight = curCfg.rightOrder
                                val orderChanged = finalLeft != initialCfg.leftOrder || finalRight != initialCfg.rightOrder
                                draggedItem = null
                                dragHoveredSide = null
                                if (committed && orderChanged) {
                                    // Keep workingConfig aligned until configFlow emits the saved value.
                                    workingConfig = curCfg
                                    latestOnUpdate { it.copy(leftOrder = finalLeft, rightOrder = finalRight) }
                                } else {
                                    workingConfig = latestConfig
                                    if (sentLivePreview && curCfg != initialCfg) {
                                        latestOnPreview(initialCfg, latestShowClockSeconds)
                                    }
                                }
                            }
                        }
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState, enabled = draggedItem == null)
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OrderListBox(
                        title = "左侧列表框",
                        badge = "挖孔左 · ${displayConfig.leftOrder.size} 项",
                        side = BarSide.LEFT,
                        items = displayConfig.leftOrder,
                        draggedItem = draggedItem,
                        highlighted = draggedItem != null && dragHoveredSide == BarSide.LEFT,
                        badgeFor = ::badgeFor,
                        isMuted = ::isMuted,
                        onZoneBounds = { bounds.leftZoneInRoot = it },
                        onItemBounds = { item, rect -> bounds.itemRectsInRoot[item] = rect },
                        onHandleBounds = { item, rect -> bounds.handleRectsInRoot[item] = rect },
                        onItemClick = { item ->
                            if (draggedItem != null) return@OrderListBox
                            when (item) {
                                StatusBarItem.CLOCK -> clockDialogInitial = safeConfig to showClockSeconds
                                StatusBarItem.NETWORK_TYPE -> networkDialogInitial = safeConfig
                                else -> Unit
                            }
                        },
                        onMoveUp = { item -> onUpdate { it.moveAdjacent(item, -1) } },
                        onMoveDown = { item -> onUpdate { it.moveAdjacent(item, 1) } },
                        onToggleSide = { item -> onUpdate { it.toggleSide(item) } }
                    )

                    OrderListBox(
                        title = "右侧列表框",
                        badge = "挖孔右 · ${displayConfig.rightOrder.size} 项",
                        side = BarSide.RIGHT,
                        items = displayConfig.rightOrder,
                        draggedItem = draggedItem,
                        highlighted = draggedItem != null && dragHoveredSide == BarSide.RIGHT,
                        badgeFor = ::badgeFor,
                        isMuted = ::isMuted,
                        onZoneBounds = { bounds.rightZoneInRoot = it },
                        onItemBounds = { item, rect -> bounds.itemRectsInRoot[item] = rect },
                        onHandleBounds = { item, rect -> bounds.handleRectsInRoot[item] = rect },
                        onItemClick = { item ->
                            if (draggedItem != null) return@OrderListBox
                            when (item) {
                                StatusBarItem.CLOCK -> clockDialogInitial = safeConfig to showClockSeconds
                                StatusBarItem.NETWORK_TYPE -> networkDialogInitial = safeConfig
                                else -> Unit
                            }
                        },
                        onMoveUp = { item -> onUpdate { it.moveAdjacent(item, -1) } },
                        onMoveDown = { item -> onUpdate { it.moveAdjacent(item, 1) } },
                        onToggleSide = { item -> onUpdate { it.toggleSide(item) } }
                    )

                    Text(
                        text = buildString {
                            append("按住左侧把手直接拖动，或长按整行即可在框内排序或跨框互移；单击「时间」可调节显秒、大小与位置偏移，单击「5G / 网络标」可自定义 5GA、5G、4G 显示文字，均实时同步到顶部状态栏；也可点右侧按钮微调，任一侧可留空。\n")
                            append("时间与歌词可分别独立排序（如时间放右侧、歌词留左侧）；桌面与锁屏支持跨挖孔放置（锁屏无歌词与通知）；控制中心仅右侧显示，按「左框 + 右框」相对顺序排列（不含时间、歌词与通知）。\n")
                            append("原生状态栏与三合一 iOS 26 支持 5G / 网络标、蜂窝信号、Wi-Fi、电池独立排序；胶囊、圆环与月弧样式整体随「电池 / 三合一」移动，但信号文字映射对原生与全部三合一样式均生效。关闭开关或恢复默认会自动还原并卸载 Hook。")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )

                    OutlinedButton(
                        onClick = { onUpdate { it.resetOrder() } },
                        enabled = !safeConfig.isDefault && draggedItem == null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (safeConfig.hasClockCustomization || safeConfig.hasNetworkLabelMapping) {
                                "恢复默认顺序与自定义设置"
                            } else {
                                "恢复默认顺序"
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                val active = draggedItem
                if (active != null) {
                    val activeSide = displayConfig.sideOf(active)
                    val activeList = if (activeSide == BarSide.LEFT) displayConfig.leftOrder else displayConfig.rightOrder
                    val activeIdx = activeList.indexOf(active).coerceAtLeast(0)
                    val maxY = (bounds.overlayHeightPx - dragCardHeightPx).coerceAtLeast(0f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .zIndex(10f)
                            .graphicsLayer {
                                translationY = (dragPointerY - dragGrabOffsetY).coerceIn(-8f, maxY + 8f)
                                scaleX = overlayScale
                                scaleY = overlayScale
                                shadowElevation = overlayElevation.toPx()
                                shape = RoundedCornerShape(14.dp)
                                clip = false
                            }
                    ) {
                        OrderBlockRow(
                            item = active,
                            side = activeSide,
                            index = activeIdx,
                            total = activeList.size.coerceAtLeast(1),
                            badge = badgeFor(active),
                            muted = isMuted(active),
                            isFloatingOverlay = true,
                            isPlaceholder = false,
                            onRowBounds = {},
                            onHandleBounds = {},
                            onClickLabel = null,
                            onMoveUp = {},
                            onMoveDown = {},
                            onToggleSide = {}
                        )
                    }
                }
            }
        }
    }

    val dialogInitial = clockDialogInitial
    if (dialogInitial != null) {
        ClockSettingsDialog(
            initialConfig = dialogInitial.first,
            initialShowSeconds = dialogInitial.second,
            connected = connected,
            onDismiss = { clockDialogInitial = null },
            onCommit = { nextX, nextY, nextSize, nextSeconds, preserveEnabled ->
                onSaveClockSettings(
                    { current ->
                        val updated = current.withClockStyle(nextX, nextY, nextSize)
                        when {
                            preserveEnabled != null -> updated.copy(enabled = preserveEnabled)
                            !updated.enabled && updated.hasClockCustomization -> updated.copy(enabled = true)
                            else -> updated
                        }
                    },
                    nextSeconds
                )
            }
        )
    }

    val netInitial = networkDialogInitial
    if (netInitial != null) {
        NetworkLabelMappingDialog(
            initialConfig = netInitial,
            connected = connected,
            onDismiss = { networkDialogInitial = null },
            onCommit = { next5ga, next5g, next4g, preserveEnabled ->
                onUpdate { current ->
                    val updated = current.withNetworkLabels(next5ga, next5g, next4g)
                    when {
                        preserveEnabled != null -> updated.copy(enabled = preserveEnabled)
                        !updated.enabled && updated.hasNetworkLabelMapping -> updated.copy(enabled = true)
                        else -> updated
                    }
                }
            }
        )
    }
}

@Composable
private fun LiveStatusHintBar(
    enabled: Boolean,
    connected: Boolean,
    isDefault: Boolean,
    isDragging: Boolean,
    onEnable: () -> Unit
) {
    val (text, tone, ink) = when {
        !enabled -> Triple(
            "开启开关后，拖拽时直接在顶部状态栏实时移动",
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        !connected -> Triple(
            "等待系统界面连接 · 连接后将在顶部状态栏实时生效",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        isDragging -> Triple(
            "正在同步顶部状态栏 · 松手保存位置",
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        isDefault -> Triple(
            "已开启 · 默认顺序（零额外 Hook），拖拽或点时间/网络标即生效",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> Triple(
            "已开启 · 拖拽、微调或点时间/网络标将在顶部状态栏实时更新",
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
    val bgColor by animateColorAsState(targetValue = tone, label = "hintBg")
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!enabled) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .clickable(onClick = onEnable)
                ) {
                    Text(
                        text = "开启",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun OrderListBox(
    title: String,
    badge: String,
    side: BarSide,
    items: List<StatusBarItem>,
    draggedItem: StatusBarItem?,
    highlighted: Boolean,
    badgeFor: (StatusBarItem) -> String?,
    isMuted: (StatusBarItem) -> Boolean,
    onZoneBounds: (Rect) -> Unit,
    onItemBounds: (StatusBarItem, Rect) -> Unit,
    onHandleBounds: (StatusBarItem, Rect) -> Unit,
    onItemClick: (StatusBarItem) -> Unit,
    onMoveUp: (StatusBarItem) -> Unit,
    onMoveDown: (StatusBarItem) -> Unit,
    onToggleSide: (StatusBarItem) -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        label = "zoneBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        },
        label = "zoneBorder"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (highlighted) 1.5.dp else 1.dp,
        label = "zoneBorderW"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { onZoneBounds(it.boundsInRoot()) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (items.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (draggedItem != null) "松手放到此处" else "拖放到此处",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items.forEachIndexed { index, item ->
                    key(item) {
                        OrderBlockRow(
                            item = item,
                            side = side,
                            index = index,
                            total = items.size,
                            badge = badgeFor(item),
                            muted = isMuted(item),
                            isFloatingOverlay = false,
                            isPlaceholder = draggedItem == item,
                            onRowBounds = { onItemBounds(item, it) },
                            onHandleBounds = { onHandleBounds(item, it) },
                            onClickLabel = if ((item == StatusBarItem.CLOCK || item == StatusBarItem.NETWORK_TYPE) && draggedItem == null) {
                                { onItemClick(item) }
                            } else {
                                null
                            },
                            onMoveUp = { onMoveUp(item) },
                            onMoveDown = { onMoveDown(item) },
                            onToggleSide = { onToggleSide(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderBlockRow(
    item: StatusBarItem,
    side: BarSide,
    index: Int,
    total: Int,
    badge: String?,
    muted: Boolean,
    isFloatingOverlay: Boolean,
    isPlaceholder: Boolean,
    onRowBounds: (Rect) -> Unit,
    onHandleBounds: (Rect) -> Unit,
    onClickLabel: (() -> Unit)?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleSide: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val slideOffsetY = remember { Animatable(0f) }
    var lastParentY by remember { mutableFloatStateOf(Float.NaN) }

    val bg = when {
        isFloatingOverlay -> MaterialTheme.colorScheme.secondaryContainer
        isPlaceholder -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val border = when {
        isFloatingOverlay -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        isPlaceholder -> BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
    val contentAlpha = when {
        isPlaceholder -> 0.22f
        muted && !isFloatingOverlay -> 0.62f
        else -> 1f
    }
    val swapLabel = if (side == BarSide.LEFT) "→右" else "←左"
    val swapDesc = if (side == BarSide.LEFT) "移到右侧" else "移到左侧"

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            // Keep onGloballyPositioned upstream of graphicsLayer so hit-testing reads the
            // untranslated slot rect, and track positionInParent so sibling rows only slide when
            // their own slot moves (unaffected by scroll or the other box's animateContentSize).
            .onGloballyPositioned { coords ->
                onRowBounds(coords.boundsInRoot())
                if (!isFloatingOverlay) {
                    val parentY = coords.positionInParent().y
                    if (!lastParentY.isNaN() && !isPlaceholder) {
                        val delta = lastParentY - parentY
                        if (abs(delta) > 1f) {
                            scope.launch {
                                slideOffsetY.snapTo(slideOffsetY.value + delta)
                                slideOffsetY.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        }
                    } else if (isPlaceholder && slideOffsetY.value != 0f) {
                        scope.launch { slideOffsetY.snapTo(0f) }
                    }
                    lastParentY = parentY
                }
            }
            .graphicsLayer {
                if (!isFloatingOverlay) translationY = slideOffsetY.value
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 4.dp, end = 4.dp)
                .alpha(contentAlpha),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 40.dp)
                    .onGloballyPositioned { onHandleBounds(it.boundsInRoot()) },
                contentAlignment = Alignment.Center
            ) {
                DragHandleDots(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f))
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (onClickLabel != null && !isFloatingOverlay && !isPlaceholder) {
                            val desc = when (item) {
                                StatusBarItem.CLOCK -> "${item.label}，点击调整显秒、大小与位置偏移"
                                StatusBarItem.NETWORK_TYPE -> "${item.label}，点击设置 5GA、5G、4G 自定义文字映射"
                                else -> "${item.label}，点击设置"
                            }
                            Modifier
                                .semantics { contentDescription = desc }
                                .clickable(onClick = onClickLabel)
                        } else {
                            Modifier
                        }
                    )
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (index + 1).toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (badge != null) {
                        val isConfigurablePill = item == StatusBarItem.CLOCK || item == StatusBarItem.NETWORK_TYPE
                        val isCustomizedPill = (item == StatusBarItem.CLOCK && badge != CLOCK_ROW_DEFAULT_BADGE) ||
                            (item == StatusBarItem.NETWORK_TYPE && badge != NETWORK_LABEL_ROW_DEFAULT_BADGE)
                        Surface(
                            color = when {
                                isCustomizedPill -> MaterialTheme.colorScheme.primaryContainer
                                isConfigurablePill -> MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.9f)
                                else -> MaterialTheme.colorScheme.tertiaryContainer
                            },
                            border = if (isConfigurablePill && !isCustomizedPill) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                            } else {
                                null
                            },
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.5.sp,
                                color = when {
                                    isCustomizedPill -> MaterialTheme.colorScheme.onPrimaryContainer
                                    isConfigurablePill -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onTertiaryContainer
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .padding(end = 2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .semantics { contentDescription = swapDesc }
                    .clickable(enabled = !isFloatingOverlay && !isPlaceholder, onClick = onToggleSide)
            ) {
                Text(
                    text = swapLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            IconButton(
                onClick = onMoveUp,
                enabled = index > 0 && !isFloatingOverlay && !isPlaceholder,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "上移",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onMoveDown,
                enabled = index < total - 1 && !isFloatingOverlay && !isPlaceholder,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "下移",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private const val CLOCK_ROW_DEFAULT_BADGE = "显秒·大小·偏移"
private const val NETWORK_LABEL_ROW_DEFAULT_BADGE = "自定义映射"

private fun formatNetworkLabelRowBadge(config: StatusBarOrderConfig): String {
    val active = buildList(3) {
        if (config.networkLabel5ga.isNotEmpty()) add("5GA→${config.networkLabel5ga}")
        if (config.networkLabel5g.isNotEmpty()) add("5G→${config.networkLabel5g}")
        if (config.networkLabel4g.isNotEmpty()) add("4G→${config.networkLabel4g}")
    }
    return when (active.size) {
        0 -> NETWORK_LABEL_ROW_DEFAULT_BADGE
        1 -> active[0]
        else -> "已映射 ${active.size} 项"
    }
}

@Composable
private fun NetworkLabelMappingDialog(
    initialConfig: StatusBarOrderConfig,
    connected: Boolean,
    onDismiss: () -> Unit,
    onCommit: (String, String, String, Boolean?) -> Unit
) {
    var draft5ga by remember(initialConfig) { mutableStateOf(initialConfig.networkLabel5ga) }
    var draft5g by remember(initialConfig) { mutableStateOf(initialConfig.networkLabel5g) }
    var draft4g by remember(initialConfig) { mutableStateOf(initialConfig.networkLabel4g) }
    val latestOnCommit by rememberUpdatedState(onCommit)

    fun sanitizeInput(raw: String): String =
        raw.replace("\n", "").replace("\r", "").take(StatusBarOrderConfig.NETWORK_LABEL_MAX_LENGTH)

    fun updateDraft(next5ga: String, next5g: String, next4g: String) {
        val ga = sanitizeInput(next5ga)
        val g = sanitizeInput(next5g)
        val lte = sanitizeInput(next4g)
        if (ga == draft5ga && g == draft5g && lte == draft4g) return
        draft5ga = ga
        draft5g = g
        draft4g = lte
        latestOnCommit(ga, g, lte, null)
    }

    val hasAnyDraft = draft5ga.isNotBlank() || draft5g.isNotBlank() || draft4g.isNotBlank()
    val hasChanged = StatusBarOrderConfig.normalizeNetworkLabelMapping(draft5ga) != initialConfig.networkLabel5ga ||
        StatusBarOrderConfig.normalizeNetworkLabelMapping(draft5g) != initialConfig.networkLabel5g ||
        StatusBarOrderConfig.normalizeNetworkLabelMapping(draft4g) != initialConfig.networkLabel4g

    fun revertAndDismiss() {
        if (hasChanged) {
            latestOnCommit(
                initialConfig.networkLabel5ga,
                initialConfig.networkLabel5g,
                initialConfig.networkLabel4g,
                initialConfig.enabled
            )
        }
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "信号文字映射",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = when {
                        !connected -> "等待系统界面连接 · 修改已实时保存"
                        !initialConfig.enabled -> "留空保持原生 · 输入即实时保存并自动开启排序"
                        else -> "留空保持原生 · 输入即实时保存并同步状态栏"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NetworkLabelField(
                    label = "5GA 显示文字",
                    placeholder = "默认 5GA（含 5G-A）",
                    value = draft5ga,
                    onChange = { updateDraft(it, draft5g, draft4g) }
                )
                NetworkLabelField(
                    label = "5G 显示文字",
                    placeholder = "默认 5G（含 5G+）",
                    value = draft5g,
                    onChange = { updateDraft(draft5ga, it, draft4g) }
                )
                NetworkLabelField(
                    label = "4G 显示文字",
                    placeholder = "默认 4G（含 4G+）",
                    value = draft4g,
                    onChange = { updateDraft(draft5ga, draft5g, it) }
                )
                Text(
                    text = "仅替换状态栏显示文字，不改变系统网络识别；原生状态栏与三合一（含 iOS 26）同步生效，最多 ${StatusBarOrderConfig.NETWORK_LABEL_MAX_LENGTH} 字。",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    TextButton(
                        onClick = { updateDraft("", "", "") },
                        enabled = hasAnyDraft
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("恢复默认文字")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = ::revertAndDismiss, enabled = hasChanged) {
                Text("撤销")
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("完成")
            }
        }
    )
}

@Composable
private fun NetworkLabelField(
    label: String,
    placeholder: String,
    value: String,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清空",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth()
    )
}

private fun formatClockRowBadge(config: StatusBarOrderConfig, showClockSeconds: Boolean): String {
    val parts = ArrayList<String>(3)
    if (showClockSeconds) parts.add("显秒")
    if (config.hasClockSizeScale) parts.add("${config.clockSizeScale}%")
    if (config.hasClockOffset) {
        if (parts.size >= 2) {
            parts.add("偏移")
        } else {
            parts.add(formatClockOffsetShort(config.clockOffsetXDp, config.clockOffsetYDp))
        }
    }
    return if (parts.isEmpty()) CLOCK_ROW_DEFAULT_BADGE else parts.joinToString(" · ")
}

@Composable
private fun ClockSettingsDialog(
    initialConfig: StatusBarOrderConfig,
    initialShowSeconds: Boolean,
    connected: Boolean,
    onDismiss: () -> Unit,
    onCommit: (Float, Float, Int, Boolean, Boolean?) -> Unit
) {
    var draftX by remember(initialConfig) { mutableFloatStateOf(initialConfig.clockOffsetXDp) }
    var draftY by remember(initialConfig) { mutableFloatStateOf(initialConfig.clockOffsetYDp) }
    var draftSize by remember(initialConfig) { mutableIntStateOf(initialConfig.clockSizeScale) }
    var draftShowSeconds by remember(initialConfig, initialShowSeconds) { mutableStateOf(initialShowSeconds) }
    val latestOnCommit by rememberUpdatedState(onCommit)

    fun updateDraft(nextX: Float, nextY: Float, nextSize: Int, nextSeconds: Boolean) {
        val nx = StatusBarOrderConfig.normalizeClockOffsetDp(
            nextX,
            StatusBarOrderConfig.CLOCK_OFFSET_X_MIN_DP,
            StatusBarOrderConfig.CLOCK_OFFSET_X_MAX_DP
        )
        val ny = StatusBarOrderConfig.normalizeClockOffsetDp(
            nextY,
            StatusBarOrderConfig.CLOCK_OFFSET_Y_MIN_DP,
            StatusBarOrderConfig.CLOCK_OFFSET_Y_MAX_DP
        )
        val ns = StatusBarOrderConfig.normalizeClockSizeScale(nextSize)
        if (nx == draftX && ny == draftY && ns == draftSize && nextSeconds == draftShowSeconds) return
        draftX = nx
        draftY = ny
        draftSize = ns
        draftShowSeconds = nextSeconds
        latestOnCommit(nx, ny, ns, nextSeconds, null)
    }

    val hasStyleDraft = draftX != 0f || draftY != 0f || draftSize != StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT
    val hasChanged = draftX != initialConfig.clockOffsetXDp ||
        draftY != initialConfig.clockOffsetYDp ||
        draftSize != initialConfig.clockSizeScale ||
        draftShowSeconds != initialShowSeconds

    fun revertAndDismiss() {
        if (hasChanged) {
            latestOnCommit(
                initialConfig.clockOffsetXDp,
                initialConfig.clockOffsetYDp,
                initialConfig.clockSizeScale,
                initialShowSeconds,
                initialConfig.enabled
            )
        }
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "时间设置",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = when {
                        !connected -> "等待系统界面连接 · 修改已实时保存"
                        !initialConfig.enabled -> "调节即实时保存 · 设大小/偏移将自动开启排序"
                        else -> "调节时顶部状态栏实时跟随并自动保存"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = { updateDraft(draftX, draftY, draftSize, !draftShowSeconds) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (draftShowSeconds) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (draftShowSeconds) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "时间显秒",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = "状态栏与下拉通知栏显秒，息屏暂停",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Md3Switch(
                            checked = draftShowSeconds,
                            onCheckedChange = { updateDraft(draftX, draftY, draftSize, it) }
                        )
                    }
                }

                ClockSizeControl(
                    value = draftSize,
                    onChange = { updateDraft(draftX, draftY, it, draftShowSeconds) }
                )

                ClockOffsetAxisControl(
                    title = "左右偏移",
                    valueLabel = formatAxisOffsetLabel(draftX, negativeDir = "左移", positiveDir = "右移"),
                    value = draftX,
                    min = StatusBarOrderConfig.CLOCK_OFFSET_X_MIN_DP,
                    max = StatusBarOrderConfig.CLOCK_OFFSET_X_MAX_DP,
                    decIcon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    incIcon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    decDesc = "向左微调",
                    incDesc = "向右微调",
                    onChange = { updateDraft(it, draftY, draftSize, draftShowSeconds) }
                )

                ClockOffsetAxisControl(
                    title = "上下偏移",
                    valueLabel = formatAxisOffsetLabel(draftY, negativeDir = "上移", positiveDir = "下移"),
                    value = draftY,
                    min = StatusBarOrderConfig.CLOCK_OFFSET_Y_MIN_DP,
                    max = StatusBarOrderConfig.CLOCK_OFFSET_Y_MAX_DP,
                    decIcon = Icons.Rounded.KeyboardArrowUp,
                    incIcon = Icons.Rounded.KeyboardArrowDown,
                    decDesc = "向上微调",
                    incDesc = "向下微调",
                    onChange = { updateDraft(draftX, it, draftSize, draftShowSeconds) }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    TextButton(
                        onClick = {
                            updateDraft(
                                0f,
                                0f,
                                StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT,
                                draftShowSeconds
                            )
                        },
                        enabled = hasStyleDraft
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("恢复默认大小与位置")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = ::revertAndDismiss, enabled = hasChanged) {
                Text("撤销")
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("完成")
            }
        }
    )
}

@Composable
private fun ClockSizeControl(
    value: Int,
    onChange: (Int) -> Unit
) {
    val min = StatusBarOrderConfig.CLOCK_SIZE_SCALE_MIN
    val max = StatusBarOrderConfig.CLOCK_SIZE_SCALE_MAX
    val isDefault = value == StatusBarOrderConfig.CLOCK_SIZE_SCALE_DEFAULT
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "时间大小",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = if (isDefault) "默认 (100%)" else "$value%",
                style = MaterialTheme.typography.labelMedium,
                color = if (!isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalIconButton(
                onClick = { onChange(value - StatusBarOrderConfig.CLOCK_SIZE_SCALE_STEP) },
                enabled = value > min,
                modifier = Modifier.size(34.dp)
            ) {
                Text(
                    text = "−",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                valueRange = min.toFloat()..max.toFloat(),
                modifier = Modifier.weight(1f)
            )
            FilledTonalIconButton(
                onClick = { onChange(value + StatusBarOrderConfig.CLOCK_SIZE_SCALE_STEP) },
                enabled = value < max,
                modifier = Modifier.size(34.dp)
            ) {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

@Composable
private fun ClockOffsetAxisControl(
    title: String,
    valueLabel: String,
    value: Float,
    min: Float,
    max: Float,
    decIcon: androidx.compose.ui.graphics.vector.ImageVector,
    incIcon: androidx.compose.ui.graphics.vector.ImageVector,
    decDesc: String,
    incDesc: String,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (value != 0f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalIconButton(
                onClick = { onChange(value - StatusBarOrderConfig.CLOCK_OFFSET_STEP_DP) },
                enabled = value > min,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(decIcon, contentDescription = decDesc, modifier = Modifier.size(18.dp))
            }
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = min..max,
                modifier = Modifier.weight(1f)
            )
            FilledTonalIconButton(
                onClick = { onChange(value + StatusBarOrderConfig.CLOCK_OFFSET_STEP_DP) },
                enabled = value < max,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(incIcon, contentDescription = incDesc, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun formatDpNumber(dp: Float): String {
    val absVal = abs(dp)
    val intVal = absVal.toInt()
    return if (absVal == intVal.toFloat()) intVal.toString() else String.format(java.util.Locale.US, "%.1f", absVal)
}

private fun formatSignedDp(dp: Float): String = when {
    dp > 0f -> "+${formatDpNumber(dp)}"
    dp < 0f -> "-${formatDpNumber(dp)}"
    else -> "0"
}

private fun formatClockOffsetShort(xDp: Float, yDp: Float): String =
    "${formatSignedDp(xDp)}, ${formatSignedDp(yDp)}dp"

private fun formatAxisOffsetLabel(dp: Float, negativeDir: String, positiveDir: String): String = when {
    dp < 0f -> "$negativeDir ${formatDpNumber(dp)} dp"
    dp > 0f -> "$positiveDir ${formatDpNumber(dp)} dp"
    else -> "默认 (0 dp)"
}

@Composable
private fun DragHandleDots(color: Color) {
    Canvas(modifier = Modifier.size(width = 10.dp, height = 16.dp)) {
        val r = size.width * 0.16f
        val xs = floatArrayOf(size.width * 0.25f, size.width * 0.75f)
        val ys = floatArrayOf(size.height * 0.18f, size.height * 0.50f, size.height * 0.82f)
        for (y in ys) {
            for (x in xs) {
                drawCircle(color = color, radius = r, center = Offset(x, y))
            }
        }
    }
}

@Composable
private fun OrderFeatureIcon(accent: Color, muted: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val h = size.height * 0.20f
        val r = CornerRadius(h / 2f, h / 2f)
        drawRoundRect(accent, Offset(0f, size.height * 0.14f), Size(size.width * 0.55f, h), r)
        drawRoundRect(muted.copy(alpha = 0.45f), Offset(size.width * 0.65f, size.height * 0.14f), Size(size.width * 0.35f, h), r)
        drawRoundRect(muted.copy(alpha = 0.45f), Offset(0f, size.height * 0.42f), Size(size.width * 0.32f, h), r)
        drawRoundRect(accent, Offset(size.width * 0.42f, size.height * 0.42f), Size(size.width * 0.58f, h), r)
        drawRoundRect(accent.copy(alpha = 0.72f), Offset(0f, size.height * 0.70f), Size(size.width * 0.44f, h), r)
        drawRoundRect(muted.copy(alpha = 0.45f), Offset(size.width * 0.54f, size.height * 0.70f), Size(size.width * 0.46f, h), r)
    }
}
