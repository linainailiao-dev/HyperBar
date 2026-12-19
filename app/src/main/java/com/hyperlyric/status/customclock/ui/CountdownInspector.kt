package com.hyperlyric.status.customclock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyperlyric.status.common.ui.Md3Switch
import com.hyperlyric.status.customclock.model.ClockCountdown
import com.hyperlyric.status.customclock.model.ClockFestival
import com.hyperlyric.status.customclock.model.CountdownStyle
import java.time.LocalDate
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CountdownInspector(
    value: ClockCountdown,
    fullscreen: Boolean = false,
    onChange: (ClockCountdown) -> Unit
) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - Math.floorMod(System.currentTimeMillis(), 60_000L))
            today = LocalDate.now()
        }
    }
    val target = remember(value.festival, value.customDate, value.yearly, today) { value.targetDate(today) }
    Text(value.display(today), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(
        text = if (target == null) "请选择日期" else "目标日期：$target  ·  " + when {
            value.festival.lunar -> "农历节日，每年自动换算"
            value.festival != ClockFestival.CUSTOM || value.yearly -> "公历，每年重复"
            else -> "仅这一次"
        },
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ClockFestival.entries.forEach { festival ->
            FilterChip(
                selected = value.festival == festival,
                onClick = {
                    val date = if (festival == ClockFestival.CUSTOM) value.customDate ?: today else value.customDate
                    onChange(value.copy(festival = festival, customDate = date))
                },
                label = { Text(festival.label, fontSize = 12.sp) }
            )
        }
    }
    if (value.festival == ClockFestival.CUSTOM) {
        var pickerOpen by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = value.customName,
            onValueChange = { if (it.length <= 12) onChange(value.copy(customName = it)) },
            label = { Text("节日或纪念日名称（最多 12 字）") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { pickerOpen = true }, modifier = Modifier.weight(1f)) {
                Text(value.customDate?.toString() ?: "选择日期")
            }
            Text("每年重复", fontSize = 13.sp)
            Md3Switch(checked = value.yearly, onCheckedChange = { onChange(value.copy(yearly = it)) })
        }
        if (pickerOpen) {
            // Material DatePicker uses UTC midnight. Do not reinterpret it in the local zone.
            val picker = rememberDatePickerState(
                initialSelectedDateMillis = (value.customDate ?: today).toEpochDay() * 86_400_000L
            )
            DatePickerDialog(
                onDismissRequest = { pickerOpen = false },
                confirmButton = {
                    TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                        picker.selectedDateMillis?.let {
                            onChange(value.copy(customDate = LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L))))
                        }
                        pickerOpen = false
                    }) { Text("确定") }
                },
                dismissButton = { TextButton(onClick = { pickerOpen = false }) { Text("取消") } }
            ) {
                ClockDialogStatusBar(fullscreen)
                DatePicker(state = picker)
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CountdownStyle.entries.forEach { style ->
            FilterChip(
                selected = value.style == style,
                onClick = { onChange(value.copy(style = style)) },
                label = { Text(style.label, fontSize = 12.sp) }
            )
        }
    }
}
