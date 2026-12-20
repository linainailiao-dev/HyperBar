package com.hyperlyric.status.customclock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hyperlyric.status.customclock.model.ClockCountdown
import com.hyperlyric.status.customclock.model.ClockAlmanac
import com.hyperlyric.status.customclock.model.isChart
import com.hyperlyric.status.customclock.model.ClockNodeType
import com.hyperlyric.status.customclock.model.CustomClockFormatter
import com.hyperlyric.status.customclock.model.WeekdayLocale
import java.time.LocalDate
import java.util.Calendar
import kotlinx.coroutines.launch

/** Use a modal window for dimming/back/focus, and a standard sheet for a custom peek height. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClockCardLibrary(
    fullscreen: Boolean,
    tab: ClockCardTab,
    onTab: (ClockCardTab) -> Unit,
    onAdd: (type: ClockNodeType, keepOpen: Boolean) -> Boolean,
    onDismiss: () -> Unit,
    preview: @Composable () -> Unit
) {
    val sheet = rememberStandardBottomSheetState(skipHiddenState = false)
    val scope = rememberCoroutineScope()
    val dismiss: () -> Unit = { scope.launch { sheet.hide() } }
    LaunchedEffect(sheet.currentValue) {
        if (sheet.currentValue == SheetValue.Hidden) onDismiss()
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ClockDialogStatusBar(fullscreen)
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            val short = maxHeight < 440.dp
            val peek = maxHeight * (if (short) 0.92f else 0.65f)
            val entrance = remember { Animatable(0f) }
            LaunchedEffect(Unit) { entrance.animateTo(1f, tween(220)) }
            BottomSheetScaffold(
                modifier = Modifier.graphicsLayer { translationY = (1f - entrance.value) * peek.toPx() },
                scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheet),
                containerColor = Color.Transparent,
                sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                sheetPeekHeight = peek,
                sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                sheetDragHandle = null,
                sheetContent = {
                    CardPicker(tab, onTab, short, dismiss, preview) { type, keepOpen ->
                        val added = sheet.targetValue != SheetValue.Hidden && onAdd(type, keepOpen)
                        if (added && !keepOpen) dismiss()
                        added
                    }
                }
            ) {
                Spacer(Modifier.fillMaxSize().clickable(onClickLabel = "关闭卡片库", onClick = dismiss))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardPicker(
    tab: ClockCardTab,
    onTab: (ClockCardTab) -> Unit,
    short: Boolean,
    dismiss: () -> Unit,
    preview: @Composable () -> Unit,
    add: (type: ClockNodeType, keepOpen: Boolean) -> Boolean
) {
    var query by rememberSaveable { mutableStateOf("") }
    val added = remember { mutableStateMapOf<ClockNodeType, Int>() }
    val focus = LocalFocusManager.current
    val sections = remember(tab, query) { clockCards(tab, query) }
    val now = remember { Calendar.getInstance() }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
        if (!short) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp)
                .size(36.dp, 4.dp).background(colors.outlineVariant, CircleShape))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("添加卡片", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { preview() }
                IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, "关闭卡片库") }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(64) },
                singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(18.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text("搜索全部卡片", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清空搜索") } }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
            )
            if (short) IconButton(onClick = dismiss) { Icon(Icons.Rounded.Close, "关闭卡片库") }
        }
        if (query.isBlank()) {
            PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent) {
                ClockCardTab.entries.forEach { item ->
                    Tab(selected = tab == item, onClick = { focus.clearFocus(); onTab(item) },
                        text = { Text(item.title, maxLines = 1) })
                }
            }
        }
        key(tab, query) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
            ) {
                if (sections.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("没有匹配的卡片，试试「时间」或「CPU」", color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 16.dp))
                    }
                }
                sections.forEachIndexed { index, section ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(section.title, style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (index == 0) Text("长按连续添加", style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant)
                        }
                    }
                    items(section.types, key = { it.key }) { type ->
                        ClockCardTile(type, now, added[type] ?: 0) { keepOpen ->
                            focus.clearFocus()
                            if (add(type, keepOpen) && keepOpen) added[type] = (added[type] ?: 0) + 1
                        }
                    }
                }
                if (sections.any { section -> section.types.any { it.metric != null || it.isChart } }) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("卡片中的数值与曲线为示例，连到状态栏输出后开始采样。",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClockCardTile(type: ClockNodeType, now: Calendar, count: Int, add: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerHigh)
            .combinedClickable(
                role = Role.Button, onClickLabel = "添加${type.cardTitle}", onClick = { add(false) },
                onLongClickLabel = "添加并继续选择", onLongClick = { add(true) }
            ).padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clearAndSetSemantics { },
            contentAlignment = Alignment.Center) { CardSample(type, now) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(type.cardTitle, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (count > 0) {
                Text("+$count", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer,
                    modifier = Modifier.background(colors.primaryContainer, CircleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp))
            } else {
                Icon(Icons.Rounded.Add, null, Modifier.size(21.dp).background(colors.primaryContainer, CircleShape)
                    .padding(3.dp), tint = colors.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun CardSample(type: ClockNodeType, now: Calendar) {
    val colors = MaterialTheme.colorScheme
    val font = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val time = CustomClockFormatter.formatTime("HH:mm", now)
    val coral = Color(0xFFFF5B6E)
    when (type) {
        ClockNodeType.COLOR, ClockNodeType.GRADIENT -> {
            val stops = if (type == ClockNodeType.COLOR) listOf(coral, coral)
                else listOf(Color(0xFF7AF0C5), Color(0xFF72C4FF))
            Spacer(Modifier.fillMaxWidth(0.78f).height(18.dp).background(Brush.horizontalGradient(stops), CircleShape))
        }
        ClockNodeType.SYSTEM_COLOR -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (light in listOf(true, false)) {
                Text("Aa", color = if (light) Color.Black else Color.White, style = font,
                    modifier = Modifier.background(if (light) Color.White else Color.Black, RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 2.dp))
            }
        }
        ClockNodeType.CHARGE_COLOR -> Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(18.dp).background(Color(0xFF38BDF8), CircleShape))
            Text("⚡", modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(Modifier.size(18.dp).background(Color(0xFF34D399), CircleShape))
        }
        ClockNodeType.FIRST_CHAR, ClockNodeType.CHAR_TINT -> {
            val pos = if (type == ClockNodeType.FIRST_CHAR) 0 else 2
            Text(buildAnnotatedString {
                append(time.take(pos))
                withStyle(SpanStyle(color = if (pos == 0) coral else colors.primary, fontWeight = FontWeight.Black)) {
                    append(time[pos])
                }
                append(time.drop(pos + 1))
            }, style = font.copy(fontSize = 21.sp))
        }
        ClockNodeType.PILL -> Text(time, style = font, color = Color.White,
            modifier = Modifier.background(Color(0xFFE43D50), CircleShape).padding(horizontal = 11.dp, vertical = 2.dp))
        ClockNodeType.CPU_TEMP, ClockNodeType.BATTERY_TEMP, ClockNodeType.CPU_USAGE, ClockNodeType.GPU_USAGE,
        ClockNodeType.POWER, ClockNodeType.MEMORY_AVAILABLE, ClockNodeType.MEMORY_USAGE,
        ClockNodeType.CPU_FREQ, ClockNodeType.GPU_FREQ, ClockNodeType.REFRESH_RATE -> {
            val metric = requireNotNull(type.metric)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(metric.format(metric.example, "label"), style = font, color = colors.primary)
                if (metric.unit == "%") {
                    Box(Modifier.width(66.dp).height(4.dp).background(colors.outlineVariant, CircleShape)) {
                        Spacer(Modifier.fillMaxWidth(metric.example / 100f).height(4.dp).background(colors.primary, CircleShape))
                    }
                }
            }
        }
        ClockNodeType.TIME -> Text(time, style = font.copy(fontSize = 21.sp))
        ClockNodeType.DATE -> Text(CustomClockFormatter.formatDate("MM/dd", now), style = font)
        ClockNodeType.WEEKDAY -> Text(CustomClockFormatter.formatWeekday("EEE", WeekdayLocale.ZH, now), style = font)
        ClockNodeType.TEXT -> Text("Aa", style = font.copy(fontSize = 22.sp), color = colors.tertiary)
        ClockNodeType.COUNTDOWN -> Text(remember(now) { ClockCountdown.DEFAULT.display(LocalDate.now()) },
            style = font.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        ClockNodeType.LUNAR, ClockNodeType.SOLAR_TERM, ClockNodeType.FESTIVAL -> {
            val label = remember(type, now) {
                val today = LocalDate.now()
                when (type) {
                    ClockNodeType.LUNAR -> ClockAlmanac.lunar(today)
                    ClockNodeType.SOLAR_TERM -> ClockAlmanac.nextTerm(today)
                    else -> ClockAlmanac.nextFestival(today)
                }
            }
            Text(label.ifEmpty { "--" }, style = font.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ClockNodeType.PROGRESS -> Box(Modifier.width(78.dp).height(7.dp).background(colors.outlineVariant, CircleShape)) {
            Spacer(Modifier.fillMaxWidth(0.62f).height(7.dp).background(colors.primary, CircleShape))
        }
        ClockNodeType.SPARKLINE -> {
            val points = remember { floatArrayOf(.18f, .29f, .21f, .76f, .5f, .65f, .32f, .42f, .24f, .84f, .71f) }
            Canvas(Modifier.width(78.dp).height(26.dp)) {
                val dx = size.width / points.lastIndex
                fun point(i: Int) = Offset(dx * i, size.height * (1f - points[i]))
                for (i in 1..points.lastIndex) {
                    drawLine(colors.primary, point(i - 1), point(i), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        ClockNodeType.OUTPUT -> Unit
    }
}
