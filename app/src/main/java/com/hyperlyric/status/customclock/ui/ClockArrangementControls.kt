package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.customclock.model.ClockArrangement
import com.hyperlyric.status.customclock.model.ClockBox
import com.hyperlyric.status.customclock.model.ClockNode
import com.hyperlyric.status.customclock.model.CustomClockGraph

/** Keep the mode switch in reach while scrolling long source names or the action strip. */
@Composable
internal fun ClockArrangementControls(
    sourceNodes: List<ClockNode>, linkedIds: Set<String>, boxes: List<ClockBox>,
    selection: ClockArrangement, arranging: Boolean, enabled: Boolean,
    onPick: (Set<String>?) -> Unit, onTap: (String) -> Unit, onArrange: (CustomClockGraph) -> Unit
) {
    val groupNumbers = remember(sourceNodes) {
        sourceNodes.map { it.groupId }.filter { it.isNotBlank() }.distinct()
            .mapIndexed { index, group -> group to index + 1 }.toMap()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallActionPill(if (arranging) "完成" else "多选", enabled) {
            onPick(if (arranging) null else selection.ids)
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            sourceNodes.forEach { n ->
                val active = n.id in selection.ids
                val linked = n.id in linkedIds
                val group = groupNumbers[n.groupId]?.let { "组$it · " }.orEmpty()
                val lock = if (n.locked) "已锁 · " else ""
                val suffix = when (n.type.key) {
                    "time", "date" -> if (n.format.isNotBlank()) " ${n.format}" else ""
                    "text" -> if (n.text.isNotBlank()) " ${n.text}" else ""
                    else -> ""
                }
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(
                        1.dp,
                        if (active) MaterialTheme.colorScheme.primary
                        else if (linked) MaterialTheme.colorScheme.outlineVariant
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .widthIn(max = 168.dp)
                        .semantics { selected = active }
                        .clickable(enabled = enabled) { onTap(n.id) }
                ) {
                    Text(
                        text = "$group$lock${n.type.title}$suffix${if (linked) "" else "(未连)"}",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = if (linked) 1f else 0.55f),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
    if (!arranging) return
    val visible = remember(boxes) { boxes.mapTo(linkedSetOf()) { it.id } }
    val clear = selection.ids.isNotEmpty() && selection.ids.containsAll(visible)
    val canSpace = enabled && !selection.locked && visible.count { it in selection.ids } >= 3
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SmallActionPill(if (clear) "清空" else "全选可见", enabled && (clear || visible.isNotEmpty())) {
            onPick(if (clear) emptySet() else visible)
        }
        if (selection.canGroup || !selection.grouped) {
            SmallActionPill("编组", enabled && selection.canGroup) { onArrange(selection.group()) }
        }
        if (selection.grouped) {
            SmallActionPill("取消组", enabled) { onArrange(selection.ungroup()) }
        }
        SmallActionPill(if (selection.locked) "解锁" else "锁定", enabled && selection.ids.isNotEmpty()) {
            onArrange(selection.setLocked(!selection.locked))
        }
        SmallActionPill("横向等距", canSpace) { onArrange(selection.distribute(boxes, horizontal = true)) }
        SmallActionPill("纵向等距", canSpace) { onArrange(selection.distribute(boxes, horizontal = false)) }
    }
}
