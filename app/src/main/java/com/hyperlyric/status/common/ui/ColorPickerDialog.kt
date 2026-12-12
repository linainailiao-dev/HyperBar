package com.hyperlyric.status.common.ui

import android.graphics.Color as Argb
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

internal fun colorHex(rgb: Int) = "%06X".format(rgb and 0xFFFFFF)
private fun hsv(rgb: Int) = FloatArray(3).also { Argb.colorToHSV(rgb, it) }
private fun rgb(h: Float, s: Float, v: Float) = Argb.HSVToColor(floatArrayOf(h, s, v))
internal val pickerSpectrum = (0..6).map { Color(rgb(it * 60f, 1f, 1f)) }
private val swatches = intArrayOf(0xFF5367, 0xFF902E, 0xFFD44F, 0x1AC58F, 0x3176EE, 0x9457ED, 0xFFFFFF, 0)

@Composable
internal fun ColorPickerDialog(
    title: String,
    initial: Int,
    onDismiss: () -> Unit,
    onApply: (Int?) -> Unit,
    resetLabel: String = "自动",
    preview: @Composable (Int) -> Unit = {}
) {
    var components by rememberSaveable { mutableStateOf(hsv(initial)) }
    var code by rememberSaveable { mutableStateOf(colorHex(initial)) }
    val (h, s, v) = components
    val selected = rgb(h, s, v)
    fun pick(hue: Float, saturation: Float, value: Float) {
        components = floatArrayOf(hue, saturation, value)
        code = colorHex(rgb(hue, saturation, value))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                preview(selected)
                PickerSurface(s, 1f - v, h) { x, y -> pick(h, x, 1f - y) }
                PickerSurface(h / 360f, 0.5f, null) { x, _ -> pick(x * 360f, s, v) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    swatches.forEach { item ->
                        val color = item or Argb.BLACK
                        Box(Modifier.size(26.dp).clip(CircleShape).background(Color(color))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { components = hsv(color); code = colorHex(color) })
                    }
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { input ->
                        val text = input.trim().removePrefix("#").uppercase()
                        if (text.length <= 6 && text.all { it in "0123456789ABCDEF" }) {
                            code = text
                            if (text.length == 6) components = hsv(text.toInt(16) or Argb.BLACK)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("色值 RRGGBB") }, prefix = { Text("#") },
                    trailingIcon = { Box(Modifier.size(24.dp).clip(CircleShape).background(Color(selected))) }
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onApply(null) }) { Text(resetLabel) }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(selected) }, enabled = code.length == 6) { Text("应用") }
        }
    )
}

@Composable
private fun PickerSurface(x: Float, y: Float, hue: Float?, onPick: (Float, Float) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    Canvas(Modifier.fillMaxWidth().height(if (hue == null) 28.dp else 146.dp)
        .clip(RoundedCornerShape(10.dp)).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun update(pos: Offset) = pick((pos.x / size.width).coerceIn(0f, 1f),
                    (pos.y / size.height).coerceIn(0f, 1f))
                down.consume()
                update(down.position)
                while (true) {
                    val move = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!move.pressed) break
                    move.consume()
                    update(move.position)
                }
            }
        }) {
        if (hue == null) drawRect(Brush.horizontalGradient(pickerSpectrum))
        else {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color(rgb(hue, 1f, 1f)))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        }
        val r = 7.dp.toPx()
        val center = Offset((x * size.width).coerceIn(r, size.width - r), (y * size.height).coerceIn(r, size.height - r))
        drawCircle(Color.Black.copy(alpha = 0.5f), r, center, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, r, center, style = Stroke(2.dp.toPx()))
    }
}
