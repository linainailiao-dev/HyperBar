package com.hyperlyric.status.combinedstatus.renderer

import android.graphics.*
import android.graphics.drawable.Drawable
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.Ios26Metrics
import com.hyperlyric.status.combinedstatus.model.SimMode
import com.hyperlyric.status.combinedstatus.model.StatusSnapshot
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Shared by the SystemUI overlay and Compose preview. Coordinates are in a 100-unit design grid. */
internal class CombinedStatusDrawable : Drawable() {
    private val defaultTypeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val iosTypeface = Typeface.create(Typeface.DEFAULT, 800, false)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        typeface = defaultTypeface
        textAlign = Paint.Align.CENTER
    }
    private val outline = Path()
    private val level = Path()
    private val measure = PathMeasure()
    // Plan A (iOS soft-rounded fan): a plump rounded drop tip plus three G1-continuous
    // rounded annular bands rebuilt only when stroke weight changes.
    private val wifiBands = Array(4) { Path() }
    private var wifiWeight = -1f
    private val bolt = Path().apply {
        moveTo(6f, -27f); lineTo(-17f, 7f); lineTo(-3f, 7f)
        lineTo(-7f, 26f); lineTo(17f, -7f); lineTo(3f, -7f); close()
    }

    // iOS 26 prebuilt geometry in 100-unit vertical space (scaled from 96u reference grid).
    private val iosScale = 100f / 96f
    private val iosWifiOuterArc = RectF(
        (64f - 79.2f) * iosScale, (91.5f - 79.2f) * iosScale,
        (64f + 79.2f) * iosScale, (91.5f + 79.2f) * iosScale
    )
    private val iosWifiMidArc = RectF(
        (64f - 47.6f) * iosScale, (91.5f - 47.6f) * iosScale,
        (64f + 47.6f) * iosScale, (91.5f + 47.6f) * iosScale
    )
    private val iosWifiWedge = Path().apply {
        val s = iosScale
        val r = 25.8f * s
        val cx = 64f * s
        val cy = 92.17f * s
        arcTo(cx - r, cy - r, cx + r, cy + r, 229.67f, 80.66f, true)
        cubicTo(84.3f * s, 75.5f * s, 84.1f * s, 78.6f * s, 80.7f * s, 81.9f * s)
        lineTo(68.3f * s, 92.8f * s)
        cubicTo(65.8f * s, 95.0f * s, 62.2f * s, 95.0f * s, 59.7f * s, 92.8f * s)
        lineTo(47.3f * s, 81.9f * s)
        cubicTo(43.9f * s, 78.6f * s, 43.7f * s, 75.5f * s, 47.3f * s, 72.5f * s)
        close()
    }
    private val iosBatteryBody = Path().apply {
        val s = iosScale
        addRoundRect(0f, 0f, 180f * s, 96f * s, 31f * s, 31f * s, Path.Direction.CW)
    }
    private val iosBatteryCap = Path().apply {
        val s = iosScale
        val x0 = 186f * s
        val w = 14f * s
        val top = 32.5f * s
        val h = 31f * s
        moveTo(x0, top)
        cubicTo(x0 + w * 0.92f, top + 1.4f * s, x0 + w, top + h * 0.25f, x0 + w, 50f)
        cubicTo(x0 + w, top + h * 0.75f, x0 + w * 0.92f, top + h - 1.4f * s, x0, top + h)
        close()
    }
    private val iosBolt = Path().apply {
        moveTo(5.4f, -26f); lineTo(-14.2f, 3.5f); lineTo(-1.2f, 3.5f)
        lineTo(-5.8f, 26f); lineTo(14.2f, -3.5f); lineTo(1.2f, -3.5f); close()
    }
    private val iosBarRect = RectF()
    private var options = CombinedStatusConfig()
    private val config get() = options.active
    private var time = ""
    private var drop = 0f
    private var state = StatusSnapshot(0)
    private var tint = Color.WHITE
    private var opacity = 255
    private var rows = state.radio.rows(config.sim)
    private var digits = "0"
    private val dual get() = rows.second != null
    private val designWidth get() = 100f * options.aspect
    private val weight get() = config.stroke / 100f
    private val batteryColor get() = state.batteryTint(config, tint)

    init { rebuildPath() }

    fun update(options: CombinedStatusConfig, snapshot: StatusSnapshot, foreground: Int, clock: String, batteryDrop: Float) {
        val nextDrop = if (options.style == CombinedStyle.CAPSULE && options.active.numbers) batteryDrop else 0f
        val displayTime = if (options.showTime) clock else ""
        if (this.options == options && state == snapshot && tint == foreground && time == displayTime && drop == nextDrop) return
        val geometryChanged = this.options != options || state != snapshot || drop != nextDrop
        drop = nextDrop
        this.options = options
        time = displayTime
        tint = foreground
        state = snapshot
        if (geometryChanged) {
            rows = state.radio.rows(config.sim)
            digits = state.battery.coerceIn(0, 100).toString()
            rebuildPath()
        }
        invalidateSelf()
    }

    private val charging get() = config.bolt && state.charging
    private val capsule get() = options.style == CombinedStyle.CAPSULE
    private val rim get() = if (options.style == CombinedStyle.CRESCENT) 8.3f else 11f

    private fun rebuildWifiBands() {
        val w = weight
        if (wifiWeight == w) return
        wifiWeight = w
        val cy = 25.5f
        val gap = 13.0f
        val thick = 8.2f * (0.75f + 0.25f * w)
        val roundRatio = 0.68f
        val halfAngleBase = 43f

        // Bar 0: plump rounded teardrop tip (no sharp vertex at the bottom).
        wifiBands[0].apply {
            rewind()
            val halfAngle = 45f
            val theta = Math.toRadians(halfAngle.toDouble())
            val rOuter = 12.6f * sqrt(w)
            val rhoTop = rOuter * 0.34f
            val rhoBot = rOuter * 0.34f
            val rO = rOuter - rhoTop
            val dO = asin((rhoTop / rO).coerceIn(-0.98f, 0.98f).toDouble())
            val dODeg = Math.toDegrees(dO).toFloat()
            val aOuterDeg = (halfAngle - dODeg).coerceAtLeast(2f)
            val aOuterRad = Math.toRadians(aOuterDeg.toDouble())
            val distO = sqrt((rO * rO - rhoTop * rhoTop).coerceAtLeast(0f))
            val distB = min(distO * 0.95f, (rhoBot / tan(theta)).toFloat())
            val actualRhoBot = (distB * tan(theta)).toFloat()

            val cxR = (rO * sin(aOuterRad)).toFloat()
            val cyR = cy - (rO * cos(aOuterRad)).toFloat()
            val cyBot = cy - (actualRhoBot / sin(theta)).toFloat()

            arcTo(-rOuter, cy - rOuter, rOuter, cy + rOuter, 270f - aOuterDeg, 2f * aOuterDeg, true)
            arcTo(cxR - rhoTop, cyR - rhoTop, cxR + rhoTop, cyR + rhoTop, 270f + aOuterDeg, 90f + dODeg, false)
            arcTo(-actualRhoBot, cyBot - actualRhoBot, actualRhoBot, cyBot + actualRhoBot, halfAngle, 180f - 2f * halfAngle, false)
            arcTo(-cxR - rhoTop, cyR - rhoTop, -cxR + rhoTop, cyR + rhoTop, 180f - halfAngle, 90f + dODeg, false)
            close()
        }

        // Bars 1..3: concentric annular bands with exact circular corner fillets.
        for (i in 1..3) {
            val halfAngle = halfAngleBase + (i - 2) * 0.8f
            val theta = Math.toRadians(halfAngle.toDouble())
            val rMid = 7.4f + gap * i
            val rInner = (rMid - thick / 2f).coerceAtLeast(2f)
            val rOuter = rMid + thick / 2f
            val halfThick = (rOuter - rInner) / 2f
            val rho = min(halfThick * 0.999f, (rOuter * sin(theta)).toFloat() * 0.92f) * roundRatio

            val rO = rOuter - rho
            val rI = rInner + rho
            val dODeg = Math.toDegrees(asin((rho / rO).coerceIn(-0.999f, 0.999f).toDouble())).toFloat()
            val dIDeg = Math.toDegrees(asin((rho / rI).coerceIn(-0.999f, 0.999f).toDouble())).toFloat()
            val aOuterDeg = (halfAngle - dODeg).coerceAtLeast(0.5f)
            val aInnerDeg = (halfAngle - dIDeg).coerceAtLeast(0.5f)
            val aOuterRad = Math.toRadians(aOuterDeg.toDouble())
            val aInnerRad = Math.toRadians(aInnerDeg.toDouble())

            val cxRO = (rO * sin(aOuterRad)).toFloat()
            val cyRO = cy - (rO * cos(aOuterRad)).toFloat()
            val cxRI = (rI * sin(aInnerRad)).toFloat()
            val cyRI = cy - (rI * cos(aInnerRad)).toFloat()

            wifiBands[i].apply {
                rewind()
                arcTo(-rOuter, cy - rOuter, rOuter, cy + rOuter, 270f - aOuterDeg, 2f * aOuterDeg, true)
                arcTo(cxRO - rho, cyRO - rho, cxRO + rho, cyRO + rho, 270f + aOuterDeg, 90f + dODeg, false)
                arcTo(cxRI - rho, cyRI - rho, cxRI + rho, cyRI + rho, halfAngle, 90f - dIDeg, false)
                arcTo(-rInner, cy - rInner, rInner, cy + rInner, 270f + aInnerDeg, -2f * aInnerDeg, false)
                arcTo(-cxRI - rho, cyRI - rho, -cxRI + rho, cyRI + rho, 90f - aInnerDeg, 90f - dIDeg, false)
                arcTo(-cxRO - rho, cyRO - rho, -cxRO + rho, cyRO + rho, 180f - halfAngle, 90f + dODeg, false)
                close()
            }
        }
    }

    private fun rebuildPath() {
        if (options.style == CombinedStyle.IOS26) {
            outline.rewind()
            level.rewind()
            return
        }
        rebuildWifiBands()
        outline.rewind()
        level.rewind()
        if (options.style == CombinedStyle.CRESCENT) {
            val end = when { dual -> -8f; rows.first != null -> -13f; else -> -35f }
            outline.arcTo(6f, 6f, 94f, 94f, 258f, end - 258f, true)
        } else {
            // The two sides are separate contours; neither crosses the text or the dots.
            val labelGap = when {
                !config.numbers && !charging -> 0f
                !config.numbers -> 17f
                charging || digits.length == 3 -> 33f
                else -> 28f
            }
            // Wait for the number to clear the rim before closing the gap over it.
            val topGap = labelGap * ((1f - drop) / .35f).coerceIn(0f, 1f)
            val bottomGap = when {
                rows.first == null -> 0f
                capsule -> 37f
                else -> 33f
            }
            val radius = if (capsule) 42f else 43f
            val cy = if (capsule) 50.5f else 50f
            val left = 7f + radius
            val right = designWidth - left
            val topX = designWidth / 2f - topGap
            val bottomX = designWidth / 2f - bottomGap
            val start = angle(bottomX, left, radius)
            val end = angle(topX, left, radius)
            if (bottomX > left) outline.moveTo(bottomX, cy + radius)
            outline.arcTo(7f, cy - radius, left + radius, cy + radius, start, 360f - end - start, bottomX <= left)
            if (topX > left) outline.lineTo(topX, cy - radius)
            if (topX > left) outline.moveTo(designWidth - topX, cy - radius)
            outline.arcTo(right - radius, cy - radius, designWidth - 7f, cy + radius,
                end - 180f, 360f - start - end, topX <= left)
            if (bottomX > left) outline.lineTo(designWidth - bottomX, cy + radius)
        }
        // Fill from bottom left to top, then down the right, skipping both openings.
        measure.setPath(outline, false)
        var remaining = measure.length * (if (options.style == CombinedStyle.CRESCENT) 1f else 2f) *
            state.battery.coerceIn(0, 100) / 100f
        do {
            measure.getSegment(0f, min(remaining, measure.length), level, true)
            remaining -= measure.length
        } while (remaining > 0f && measure.nextContour())
    }

    private fun angle(x: Float, cx: Float, radius: Float): Float =
        Math.toDegrees(acos(((x - cx) / radius).coerceIn(-1f, 0f).toDouble())).toFloat()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val scale = min(b.width() / designWidth, b.height() / 100f)
        val save = canvas.save()
        try {
            canvas.translate(b.exactCenterX() - designWidth * scale * .5f, b.exactCenterY() - 50f * scale)
            canvas.scale(scale, scale)
            if (options.style == CombinedStyle.IOS26) {
                paint.typeface = iosTypeface
                ios26(canvas)
                paint.typeface = defaultTypeface
                return
            }
            paint.typeface = defaultTypeface
            pen(batteryColor, rim * weight, .22f)
            canvas.drawPath(outline, paint)
            pen(batteryColor, rim * weight)
            canvas.drawPath(level, paint)
            when (options.style) {
                CombinedStyle.CRESCENT -> crescent(canvas, charging)
                else -> {
                    canvas.topLabel()
                    if (capsule) capsule(canvas) else ring(canvas)
                }
            }
        } finally { canvas.restoreToCount(save) }
    }

    private fun pen(color: Int, stroke: Float = 0f, alpha: Float = 1f) {
        paint.style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
        paint.color = color
        paint.alpha = (opacity * alpha * Color.alpha(color) / 255f).toInt()
        paint.strokeWidth = stroke
    }

    private inline fun Canvas.at(x: Float, y: Float, scale: Float, angle: Float = 0f, body: Canvas.() -> Unit) {
        val count = save()
        translate(x, y); rotate(angle); scale(scale, scale)
        body()
        restoreToCount(count)
    }

    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, color: Int, limit: Float) {
        pen(color)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size
        val measured = paint.measureText(value)
        if (measured > limit) paint.textSize *= limit / measured
        drawText(value, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    private fun Canvas.networkLabel(value: String, x: Float, y: Float, size: Float, color: Int, limit: Float) {
        if (!value.equals("5GA", ignoreCase = true)) {
            label(value, x, y, size, color, limit)
            return
        }
        // Render 5GA as full-size "5G" + baseline-aligned small-cap "A" (72% height, tight spacing).
        pen(color)
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = size
        val wMain = paint.measureText("5G")
        val gap = size * 0.03f
        paint.textSize = size * 0.72f
        val wSub = paint.measureText("A")
        val total = wMain + gap + wSub
        val fit = if (total > limit && total > 0f) limit / total else 1f
        val mainSize = size * fit
        val subSize = mainSize * 0.72f
        paint.textSize = mainSize
        val effMain = paint.measureText("5G")
        val effGap = mainSize * 0.03f
        val effTotal = effMain + effGap + wSub * fit
        val startX = x - effTotal / 2f
        val baselineY = y - (paint.ascent() + paint.descent()) / 2f
        drawText("5G", startX, baselineY, paint)
        paint.textSize = subSize
        drawText("A", startX + effMain + effGap, baselineY, paint)
        paint.textAlign = Paint.Align.CENTER
    }

    private fun Canvas.percent(x: Float, y: Float, k: Float) {
        label(digits, x, y, 56f * k * config.textScale / 100f, batteryColor, 71f * k)
    }

    private fun Canvas.flash(x: Float, y: Float, k: Float) = at(x, y, k) {
        pen(batteryColor); drawPath(bolt, paint)
    }

    private fun Canvas.network(x: Float, y: Float, k: Float, angle: Float = 0f) {
        val strength = state.radio.wifi
        if (strength == null) {
            networkLabel(state.radio.network, x, y, 50f * k, tint, 68f * k)
            return
        }
        at(x, y, k * config.wifiScale / 100f, angle) {
            for (i in wifiBands.indices) {
                pen(tint, alpha = if (i < strength) 1f else .2f)
                drawPath(wifiBands[i], paint)
            }
        }
    }

    private fun Canvas.signal(x: Float, y: Float, k: Float, angle: Float = 0f, curved: Boolean = false) {
        val first = rows.first ?: return
        val radius = (if (dual) 4.55f else 5.45f) * sqrt(weight)
        at(x, y, k, angle) {
            for (row in 0..(if (dual) 1 else 0)) {
                val strength = if (row == 0) first else rows.second ?: 0
                val cy = if (dual) (row - .5f) * 11.8f else 0f
                for (i in 0..3) {
                    pen(tint, alpha = if (i < strength) 1f else .23f)
                    val offset = if (!curved) 0f else if (i == 0 || i == 3) -4f else 1f
                    drawCircle((i - 1.5f) * 14f, cy + offset, radius, paint)
                }
            }
        }
    }

    private fun Canvas.topLabel() {
        val center = designWidth / 2f
        val inside = if (config.swap) designWidth - 60f else 60f
        val slide = ((drop - .4f) / .6f).coerceIn(0f, 1f)
        val cx = center + (inside - center) * slide
        val cy = 10.5f + ((if (dual) 48f else 51f) - 10.5f) * drop
        if (config.numbers) {
            val limit = when { charging -> 34f; digits.length == 3 -> 45f; else -> 38f }
            val size = if (capsule) 28f + 18f * slide else 26f
            label(digits, cx + if (charging) 6f + 3f * slide else 0f, cy,
                size * config.textScale / 100f, batteryColor, limit + 23f * slide)
        }
        if (charging) flash(if (config.numbers) cx - 17f - 12f * slide else cx, cy, .37f + .24f * slide)
    }

    private fun capsule(canvas: Canvas) = with(canvas) {
        signal(designWidth / 2f, if (dual) 87f else 92f, 1f)
        val y = if (dual) 48f else 51f
        if (options.showTime || options.batteryInside) {
            if (options.showTime && drop < .3f) {
                val timeWidth = designWidth - 104f
                val timeCenter = 21f + timeWidth / 2f
                val alpha = ((1f - drop / .3f) * 255).toInt()
                val ink = (tint and 0x00FFFFFF) or (alpha shl 24)
                label(time, if (config.swap) designWidth - timeCenter else timeCenter, y, 36f, ink, timeWidth)
            }
            val distance = 44f + 6f * drop
            network(if (config.swap) distance else designWidth - distance, y, .64f + .10f * drop)
        } else {
            network(designWidth / 2f, y, .87f)
        }
    }

    private fun crescent(canvas: Canvas, charging: Boolean) = with(canvas) {
        signal(if (dual) 81f else 80f, if (dual) 35f else 34f, .62f, -40f)
        network(63f, 19.5f, .5f, -40f)
        if (config.numbers) percent(if (charging) 47f else 44f, 57f, if (charging) .56f else .65f)
        if (charging) flash(if (config.numbers) 23f else 45f, 54f, if (config.numbers) .41f else .98f)
    }

    private fun ring(canvas: Canvas) = with(canvas) {
        signal(50f, if (dual) 86f else 91f, if (dual) .92f else 1f, curved = true)
        val y = if (dual) 48f else 51f
        // Allow for the fan's outer corners and the ring's inner edge at heavier weights.
        val k = if (state.radio.wifi == null) .82f else min(.94f, (110f - 16f * weight) / config.wifiScale)
        network(50f, y, k)
    }

    private fun isBrightColor(color: Int): Boolean {
        val luma = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
        return luma > 145f
    }

    private fun ios26(canvas: Canvas) = with(canvas) {
        val s = iosScale
        val darkBg = isBrightColor(tint)
        val inactiveAlpha = if (darkBg) 0.33f else 0.27f
        val trackAlpha = if (darkBg) 0.36f else 0.30f
        val gapScale = config.iconGap / 100f
        val gap = Ios26Metrics.GAP * gapScale
        var cursorX = Ios26Metrics.PAD_LEFT * gapScale

        // 1. Signal cluster (143.75u wide when enabled: dual-SIM stacked bars+dots or single-SIM 4 bars).
        if (config.sim != SimMode.NONE) {
            val strokeScale = 0.82f + 0.18f * weight
            val barW = 24f * s * strokeScale
            val halfBar = barW * 0.5f
            val primary = rows.first ?: 0
            val secondary = rows.second
            if (secondary != null) {
                val upperBottom = 59f * s
                val lowerTop = 69f * s
                val lowerBottom = 94f * s
                for (i in 0..3) {
                    val cx = cursorX + (12f + i * 38f) * s
                    val uh = IOS_DUAL_UPPER_H[i] * s
                    pen(tint, alpha = if (i < primary) 1f else inactiveAlpha)
                    iosBarRect.set(cx - halfBar, upperBottom - uh, cx + halfBar, upperBottom)
                    drawRoundRect(iosBarRect, halfBar, halfBar, paint)

                    pen(tint, alpha = if (i < secondary) 1f else inactiveAlpha)
                    iosBarRect.set(cx - halfBar, lowerTop, cx + halfBar, lowerBottom)
                    drawRoundRect(iosBarRect, halfBar, halfBar, paint)
                }
            } else {
                val bottom = 94f * s
                for (i in 0..3) {
                    val cx = cursorX + (12f + i * 38f) * s
                    val h = IOS_SINGLE_H[i] * s
                    pen(tint, alpha = if (i < primary) 1f else inactiveAlpha)
                    iosBarRect.set(cx - halfBar, bottom - h, cx + halfBar, bottom)
                    drawRoundRect(iosBarRect, halfBar, halfBar, paint)
                }
            }
            cursorX += Ios26Metrics.SIGNAL_W + gap
        }

        // 2. iOS 26 3-tier Wi-Fi (133.33u) or cellular network text (with small-cap A for 5GA).
        val netW = Ios26Metrics.NET_W
        val netCx = cursorX + netW * 0.5f
        val wifiStrength = state.radio.wifi
        if (wifiStrength != null) {
            val tier = ((wifiStrength.coerceIn(0, 4) * 3 + 2) / 4).coerceIn(0, 3)
            val wifiK = config.wifiScale / 100f
            val strokeScale = 0.78f + 0.22f * weight
            val saved = save()
            translate(netCx, 50f)
            scale(wifiK, wifiK)
            translate(-netW * 0.5f, -50f)
            pen(tint, 20.0f * s * strokeScale, if (tier >= 3) 1f else inactiveAlpha)
            drawArc(iosWifiOuterArc, 227.7f, 84.6f, false, paint)
            pen(tint, 19.4f * s * strokeScale, if (tier >= 2) 1f else inactiveAlpha)
            drawArc(iosWifiMidArc, 228.5f, 83.0f, false, paint)
            pen(tint, alpha = if (tier >= 1) 1f else inactiveAlpha)
            drawPath(iosWifiWedge, paint)
            restoreToCount(saved)
        } else {
            networkLabel(
                state.radio.network,
                netCx,
                50f,
                90f * config.textScale / 100f,
                tint,
                netW
            )
        }
        cursorX += netW + gap

        // 3. iOS 26 borderless solid-fill continuous-corner battery (187.5u body + 6.25u gap + 14.58u cap).
        val bodyW = 180f * s
        val pct = state.battery.coerceIn(0, 100)
        val fillColor = batteryColor
        val coloredStatus = config.statusColors && fillColor != tint
        val trackColor = if (coloredStatus && darkBg) fillColor else tint
        val effectiveTrackAlpha = if (coloredStatus) (if (darkBg) 0.34f else 0.28f) else trackAlpha
        val digitColor = if (isBrightColor(fillColor)) 0xFF0B0D14.toInt() else Color.WHITE

        val batSave = save()
        translate(cursorX, 0f)

        val clipSave = save()
        clipPath(iosBatteryBody)
        pen(trackColor, alpha = effectiveTrackAlpha)
        drawRect(0f, 0f, bodyW, 100f, paint)
        if (pct > 0) {
            pen(fillColor)
            drawRect(0f, 0f, bodyW * pct / 100f, 100f, paint)
        }
        restoreToCount(clipSave)

        val showDigits = config.numbers
        if (showDigits) {
            val threeDigits = digits.length >= 3
            val baseSize = 86f * config.textScale / 100f
            val digitSize = when {
                threeDigits && charging -> baseSize * 0.72f
                threeDigits -> baseSize * 0.80f
                charging -> baseSize * 0.88f
                else -> baseSize
            }
            val textX = if (charging) bodyW * 0.435f else bodyW * 0.5f
            val textLimit = if (charging) bodyW * 0.58f else bodyW * 0.78f
            label(digits, textX, 51f, digitSize, digitColor, textLimit)
            if (charging) {
                at(bodyW * (if (threeDigits) 0.84f else 0.815f), 50f, if (threeDigits) 0.82f else 0.96f) {
                    pen(digitColor)
                    drawPath(iosBolt, paint)
                }
            }
        } else if (charging) {
            at(bodyW * 0.5f, 50f, 1.18f) {
                pen(digitColor)
                drawPath(iosBolt, paint)
            }
        }

        if (pct >= 100) {
            pen(fillColor)
        } else {
            pen(tint, alpha = trackAlpha)
        }
        drawPath(iosBatteryCap, paint)
        restoreToCount(batSave)
    }

    companion object {
        const val DROP_MS = 300
        private val IOS_DUAL_UPPER_H = floatArrayOf(30f, 39f, 49f, 59f)
        private val IOS_SINGLE_H = floatArrayOf(34f, 52f, 72f, 92f)
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
