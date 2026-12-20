package com.hyperlyric.status.combinedstatus.renderer

import android.graphics.*
import android.graphics.drawable.Drawable
import android.util.SparseArray
import androidx.core.graphics.ColorUtils
import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import com.hyperlyric.status.combinedstatus.model.CombinedStyle
import com.hyperlyric.status.combinedstatus.model.Ios26Metrics
import com.hyperlyric.status.combinedstatus.model.RadioState
import com.hyperlyric.status.combinedstatus.model.SimMode
import com.hyperlyric.status.combinedstatus.model.StatusSnapshot
import com.hyperlyric.status.combinedstatus.model.StyleSettings
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Shared by the SystemUI overlay and Compose preview. Coordinates are in a 100-unit design grid. */
internal class CombinedStatusDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        typeface = defaultTypeface
        textAlign = Paint.Align.CENTER
    }

    private fun typefaceForWeight(weight: Int): Typeface =
        resolveTypeface(weight, options.style == CombinedStyle.IOS26)
    private val outline = Path()
    private val level = Path()
    private val measure = PathMeasure()
    // Plan A (iOS soft-rounded fan): a plump rounded drop tip plus three G1-continuous
    // rounded annular bands rebuilt only when stroke weight changes.
    private val wifiBands = Array(4) { Path() }
    private var wifiWeight = -1f
    private val iosBarRect = RectF()
    private var duoLayout: AppleDuoLayout? = null
    private var options = CombinedStatusConfig()
    private val config get() = options.active
    private var hideNetwork = false
    private var time = ""
    private var collapse = 0f
    private val timeAlpha get() = ((1f - collapse / .3f) * 255).toInt()
    val drawsTime: Boolean get() = options.showTime && time.isNotEmpty() && timeAlpha > 0 && opacity > 0 && !bounds.isEmpty
    private var numberReveal = 0f
    private var chargeReveal = 0f
    private var boltReveal = 0f
    // The host invalidates the overlay only, without rebuilding paths for each sweep frame.
    var chargePhase = 0f
    private var fanReveal = 0f
    private var hotspotReveal = 0f
    private val wireless get() = (fanReveal + hotspotReveal).coerceIn(0f, 1f)
    // Hold the outgoing artwork while the radio snapshot already describes the new connection.
    private var lastWifiLevel = 0
    private var lastCellLabel = "–"
    private var state = StatusSnapshot(0)
    private var tint = Color.WHITE
    private var opacity = 255
    private var rows = state.radio.rows(config.sim)
    private var digits = "0"
    private val dual get() = rows.second != null
    var ios26PartMask: Int = PART_ALL
    private val showNetworkSlot get() = options.showsNetworkSlot(state.radio.wifi != null, hideNetwork)
    private val ios26NetSlotWidth: Float
        get() = ios26NetworkSlotWidth(config, state.radio)
    private val designWidth: Float
        get() {
            if (options.style != CombinedStyle.IOS26) {
                return 100f * options.aspect(showNetwork = showNetworkSlot)
            }
            if (ios26PartMask == PART_ALL) {
                return 100f * options.aspect(
                    showNetwork = showNetworkSlot,
                    networkSlotWidthOverride = if (showNetworkSlot) ios26NetSlotWidth else null
                )
            }
            val gap = Ios26Metrics.GAP * (config.iconGap / 100f)
            var total = 0f
            var count = 0
            if ((ios26PartMask and PART_SIGNAL) != 0 && config.sim != SimMode.NONE) {
                total += Ios26Metrics.signalWidth(config.signalScale)
                count++
            }
            if ((ios26PartMask and PART_NETWORK) != 0 && showNetworkSlot) {
                if (count > 0) total += gap
                total += ios26NetSlotWidth
                count++
            }
            if ((ios26PartMask and PART_BATTERY) != 0) {
                if (count > 0) total += gap
                total += Ios26Metrics.batteryWidth(config.batteryScale)
            }
            return total.coerceAtLeast(1f)
        }
    private val weight get() = config.stroke / 100f
    private val batteryColor get() = state.batteryTint(config, tint)
    private var duoColor = Color.WHITE

    init { rebuildPath() }

    fun update(
        options: CombinedStatusConfig,
        snapshot: StatusSnapshot,
        foreground: Int,
        clock: String,
        collapseProgress: Float,
        hideNetwork: Boolean = false,
        numberProgress: Float = if (options.isDuo && options.active.numbers) 1f else 0f,
        fanProgress: Float = snapshot.radio.duoLink.fan,
        hotspotProgress: Float = snapshot.radio.duoLink.hotspot,
        chargeProgress: Float = if (snapshot.charging) 1f else 0f,
        boltProgress: Float = if (snapshot.charging && options.active.bolt) 1f else 0f
    ) {
        val nextCollapse = if (options.isDuo && hideNetwork) 1f else collapseProgress
        val showLink = options.isDuo && !hideNetwork
        val nextFan = if (showLink) fanProgress else 0f
        val nextHotspot = if (showLink) hotspotProgress else 0f
        val linkChanged = fanReveal != nextFan || hotspotReveal != nextHotspot
        val nextBolt = if (options.isDuo) boltProgress else 0f
        val nextCharge = if (options.isDuo) chargeProgress else 0f
        val displayTime = if (options.showTime) clock else ""
        if (this.options == options && this.hideNetwork == hideNetwork &&
            state == snapshot && tint == foreground && time == displayTime &&
            collapse == nextCollapse && numberReveal == numberProgress && !linkChanged &&
            boltReveal == nextBolt && chargeReveal == nextCharge
        ) return
        val contentChanged = this.options != options || this.hideNetwork != hideNetwork || state != snapshot
        val geometryChanged = contentChanged || collapse != nextCollapse || numberReveal != numberProgress ||
            boltReveal != nextBolt || (linkChanged && collapse > 0f)
        boltReveal = nextBolt
        chargeReveal = nextCharge
        fanReveal = nextFan
        hotspotReveal = nextHotspot
        numberReveal = numberProgress
        collapse = nextCollapse
        this.options = options
        this.hideNetwork = hideNetwork
        time = displayTime
        tint = foreground
        state = snapshot
        if (options.isDuo) {
            val idle = state.batteryTint(config, tint, charging = false)
            duoColor = if (config.statusColors) ColorUtils.blendARGB(idle, config.chargingColor, chargeReveal) else tint
        }
        if (contentChanged) {
            if (options.isDuo) {
                val wifi = state.radio.wifi
                if (wifi == null) lastCellLabel = state.radio.network else lastWifiLevel = wifi
            }
            rows = state.radio.rows(config.sim)
            digits = state.battery.coerceIn(0, 100).toString()
        }
        if (geometryChanged) rebuildPath()
        invalidateSelf()
    }

    private val charging get() = config.bolt && state.charging
    private val capsule get() = options.style == CombinedStyle.CAPSULE
    private val rim get() = if (options.style == CombinedStyle.CRESCENT) 8.3f else 11f

    private fun rebuildWifiBands() {
        val w = config.wifiStroke / 100f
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
        if (options.isDuo) {
            rebuildDuoCutout()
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
            val textK = config.textScale / 100f
            val boltK = config.boltScale / 100f
            val labelGap = when {
                !config.numbers && !charging -> 0f
                !config.numbers -> (17f * boltK).coerceIn(11f, 26f)
                charging || digits.length == 3 -> (33f * maxOf(textK, boltK)).coerceIn(24f, 43f)
                else -> (28f * textK).coerceIn(20f, 38f)
            }
            // Wait for the number to clear the rim before closing the gap over it.
            val topGap = labelGap * ((1f - collapse) / .35f).coerceIn(0f, 1f)
            val sigK = config.signalScale / 100f
            val bottomGap = when {
                rows.first == null -> 0f
                capsule -> (37f * sigK).coerceIn(24f, 46f)
                else -> (33f * sigK).coerceIn(22f, 42f)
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
                ios26(canvas)
                paint.typeface = defaultTypeface
                return
            }
            paint.typeface = defaultTypeface
            if (options.isDuo) {
                duoLayout?.let { canvas.drawDuo(it) }
                return
            }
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

    private fun Canvas.label(value: String, x: Float, y: Float, size: Float, color: Int, limit: Float, fontWeight: Int = config.textWeight) {
        paint.typeface = typefaceForWeight(fontWeight)
        pen(color)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size
        val measured = paint.measureText(value)
        if (measured > limit) paint.textSize *= limit / measured
        drawText(value, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    private fun Canvas.networkLabel(value: String, x: Float, y: Float, size: Float, color: Int, limit: Float) {
        if (!isFiveGaLabel(value)) {
            label(value, x, y, size, color, limit, config.networkWeight)
            return
        }
        // Render 5GA as full-size "5G" + baseline-aligned small-cap "A" (72% height, tight spacing).
        paint.typeface = typefaceForWeight(config.networkWeight)
        pen(color)
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = size
        val wMain = paint.measureText("5G")
        val gap = size * FIVE_GA_GAP_RATIO
        paint.textSize = size * FIVE_GA_SUB_SCALE
        val wSub = paint.measureText("A")
        val total = wMain + gap + wSub
        val fit = if (total > limit && total > 0f) limit / total else 1f
        val mainSize = size * fit
        val subSize = mainSize * FIVE_GA_SUB_SCALE
        paint.textSize = mainSize
        val effMain = paint.measureText("5G")
        val effGap = mainSize * FIVE_GA_GAP_RATIO
        val effTotal = effMain + effGap + wSub * fit
        val startX = x - effTotal / 2f
        val baselineY = y - (paint.ascent() + paint.descent()) / 2f
        drawText("5G", startX, baselineY, paint)
        paint.textSize = subSize
        drawText("A", startX + effMain + effGap, baselineY, paint)
        paint.textAlign = Paint.Align.CENTER
    }

    private fun Canvas.percent(x: Float, y: Float, k: Float) {
        label(digits, x, y, 56f * k * config.textScale / 100f, batteryColor, 71f * k, config.textWeight)
    }

    private fun Canvas.flash(x: Float, y: Float, k: Float) {
        val s = k * (config.boltScale / 100f)
        val thick = config.boltStroke / 100f
        val count = save()
        translate(x, y)
        scale(s * thick, s)
        pen(batteryColor)
        drawPath(bolt, paint)
        restoreToCount(count)
    }

    private fun Canvas.drawHotspot(
        x: Float, y: Float, scale: Float, angle: Float = 0f, strength: Int = 4, visibility: Float = 1f
    ) {
        val strokeScale = 0.45f + 0.55f * (config.wifiStroke / 100f)
        val alpha = if (strength > 0) 1f else .45f
        at(x, y, scale, angle) {
            pen(tint, 12.6f * strokeScale, alpha * visibility)
            drawPath(hotspotLeftLink, paint)
            drawPath(hotspotRightLink, paint)
        }
    }

    private fun Canvas.network(x: Float, y: Float, k: Float, angle: Float = 0f) {
        val strength = state.radio.wifi
        if (strength == null) {
            if (!config.showNetworkLabel) return
            val netK = config.networkScale / 100f
            networkLabel(state.radio.network, x, y, 50f * k * netK, tint, 68f * k * netK.coerceAtMost(1.25f))
            return
        }
        if (state.radio.wifiHotspot) {
            drawHotspot(x, y, 0.62f * k * (config.wifiScale / 100f), angle, strength)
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
        val radius = (if (dual) 4.55f else 5.45f) * sqrt(config.signalStroke / 100f)
        at(x, y, k * (config.signalScale / 100f), angle) {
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
        val slide = ((collapse - .4f) / .6f).coerceIn(0f, 1f)
        val cx = center + (inside - center) * slide
        val cy = 10.5f + ((if (dual) 48f else 51f) - 10.5f) * collapse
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
            if (drawsTime) {
                val timeWidth = designWidth - 104f
                val timeCenter = 21f + timeWidth / 2f
                val ink = (tint and 0x00FFFFFF) or (timeAlpha shl 24)
                label(time, if (config.swap) designWidth - timeCenter else timeCenter, y, 36f * (config.clockScale / 100f), ink, timeWidth, config.clockWeight)
            }
            val distance = 44f + 6f * collapse
            network(if (config.swap) distance else designWidth - distance, y, .64f + .10f * collapse)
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

    /** Only reserve space on the rim where there is content. */
    private fun rebuildDuoCutout() {
        val layout = duoLayout ?: AppleDuoLayout().also { duoLayout = it }
        // Give the label a head start so the round caps never sweep through it.
        val closedByLabel = ((collapse - .26f) / .74f).coerceIn(0f, 1f)
        // Make room for the SIM dots before they reach the bottom of the ring.
        val closure = if (rows.first == null) 1f else closedByLabel * (1f - wireless / .65f).coerceAtLeast(0f)
        layout.update(config, state.battery, charging, closure, numberReveal, boltReveal)
        outline.rewind()
        if (layout.topHalf == 0f) return
        val l = 50f - layout.topHalf
        val r = 50f + layout.topHalf
        val bottom = 2f * layout.topY + .1f
        val corner = min(10f, layout.topHalf)
        val shoulder = corner / 10f
        outline.apply {
            moveTo(l, -3f); lineTo(l, 7f)
            quadTo(l - 1.74f * shoulder, 12f, l + 2f * shoulder, bottom - 5.1f)
            quadTo(l + 4.9f * shoulder, bottom, l + corner, bottom)
            lineTo(r - corner, bottom)
            quadTo(r - 4.9f * shoulder, bottom, r - 2f * shoulder, bottom - 5.1f)
            quadTo(r + 1.74f * shoulder, 12f, r, 7f); lineTo(r, -3f); close()
        }
    }

    private fun Canvas.drawDuo(layout: AppleDuoLayout) {
        val fade = if (isBrightColor(tint)) .235f else .245f
        val thickness = 8f * weight
        val r = 49.9f - thickness * .5f
        val cy = layout.centerY
        val save = save()
        if (layout.topHalf > 0f) clipOutPath(outline)
        pen(tint, thickness, fade)
        drawArc(50f - r, cy - r, 50f + r, cy + r, layout.start, layout.track, false, paint)
        if (layout.sweep > 0f) {
            pen(duoColor, thickness)
            drawArc(50f - r, cy - r, 50f + r, cy + r, layout.start, layout.sweep, false, paint)
            if (chargePhase > 0f && chargePhase < 1f && chargeReveal > 0f) {
                duoGlint(layout, r, thickness)
            }
        }
        restoreToCount(save)
        if (layout.topHalf > 0f) duoHeader(layout)

        val first = rows.first
        val progress = wireless
        val labelY = if (first == null) layout.soloY else 83.05f + layout.offset
        val labelFade = if (first == null) 1f - progress else (1f - progress / .40f).coerceAtLeast(0f)
        val labelAlpha = (1f - collapse / .52f).coerceAtLeast(0f) * labelFade
        if (labelAlpha > 0f) duoLabel(lastCellLabel, labelY, labelAlpha)
        if (first != null) duoSignal(layout, first, fade, progress)

        // The fan unfolds into the space vacated by the bars. A hotspot swap keeps the dots still.
        val reveal = if (first == null) progress else ((progress - .40f) / .60f).coerceIn(0f, 1f)
        if (reveal <= 0f) return
        val y = if (first == null) layout.soloY else 45.54f - layout.offset * .5f
        val k = min(config.wifiScale / 100f, (y - 2f * layout.topY) / 16.8f) * (.72f + .28f * reveal)
        val center = y - 3f * (1f - reveal)
        val alpha = reveal / progress
        if (fanReveal > 0f) duoFan(lastWifiLevel, center, k, fade, fanReveal * alpha)
        if (hotspotReveal > 0f) drawHotspot(50f, center, .46f * k, strength = lastWifiLevel,
            visibility = hotspotReveal * alpha)
    }

    // Clip every layer to the filled sweep and the same header cutout as the battery ring.
    private fun Canvas.duoGlint(layout: AppleDuoLayout, r: Float, thickness: Float) {
        val span = min(25f, layout.sweep * .30f)
        val head = (layout.sweep + 2f * span) * chargePhase - span
        val light = if (minOf(Color.red(duoColor), Color.green(duoColor), Color.blue(duoColor)) > 192) {
            Color.BLACK
        } else Color.WHITE
        val cy = layout.centerY
        for (band in 1..3) {
            val half = span * band / 3f
            val from = (head - half).coerceAtLeast(0f)
            val to = min(head + half, layout.sweep)
            if (to <= from) continue
            val fade = min(1f, (to - from) / half)
            val strength = if (light == Color.WHITE) .32f else .18f
            pen(light, thickness, strength * fade * chargeReveal)
            drawArc(50f - r, cy - r, 50f + r, cy + r, layout.start + from, to - from, false, paint)
        }
    }

    private fun Canvas.duoHeader(layout: AppleDuoLayout) {
        if (layout.digitAlpha > 0f) {
            val ink = (duoColor and 0x00FFFFFF) or ((Color.alpha(duoColor) * layout.digitAlpha).toInt() shl 24)
            val x = 50f - 6.8f * layout.boltWidth
            at(x, layout.topY, layout.digitScale) {
                if (config.textWeight != 900) {
                    label(digits, 0f, 0f, 28f, ink, 19.4f * digits.length)
                } else {
                    translate(-8f - (digits.length - 1) * 9.7f, -10f)
                    for (digit in digits) {
                        pen(ink, if (digit == '4' || digit == '8') 0f else 5.05f)
                        drawPath(AppleDuoGlyphs.digits[digit - '0'], paint)
                        translate(19.4f, 0f)
                    }
                }
            }
        }
        if (layout.boltAlpha > 0f) {
            val alpha = layout.boltAlpha
            val pulse = 4f * chargePhase * (1f - chargePhase) * chargeReveal
            val size = .96f * layout.boltScale * (1f - .14f * pulse)
            at(layout.boltX, layout.topY + 2f * (1f - alpha), size) {
                scale(config.boltStroke / 100f, 1f); translate(-7.1f, -10.3f)
                pen(duoColor, alpha = alpha * (1f - .22f * pulse))
                drawPath(AppleDuoGlyphs.bolt, paint)
            }
        }
    }

    /** Each SIM keeps its four marks: morph the bars into dots while moving them below Wi-Fi. */
    private fun Canvas.duoSignal(layout: AppleDuoLayout, first: Int, fade: Float, progress: Float) {
        val pairedY = (if (dual) 45.2f else 46.63f + .65f * numberReveal) - layout.offset * .5f
        val center = pairedY + (layout.soloY - pairedY) * collapse
        val height = if (dual) 14.57f else 12.55f
        val barScale = min(config.signalScale / 100f, (center - 2f * layout.topY) / height)
        val dotScale = layout.dotsScale(config, dual)
        val stroke = config.signalStroke / 100f
        val radius = 4.06f * sqrt(stroke) * dotScale
        val barUnit = if (dual) .31f * barScale else barScale
        val halfBar = (if (dual) 12f else 3.275f) * stroke * barUnit
        val pitch = (if (dual) 38f else 10.49f) * barUnit
        val shape = (progress / .82f).coerceAtMost(1f)
        val halfWidth = halfBar + (radius - halfBar) * shape
        val spacing = pitch + (12.13f * dotScale - pitch) * progress
        for (row in 0..(if (dual) 1 else 0)) {
            val strength = if (row == 0) first else rows.second ?: 0
            val dotY = 83.21f + layout.offset + (if (dual) (row - .5f) * 12.24f * dotScale else 0f)
            // Same 138 × 94 dual-SIM coordinates as stackedSignal(), centered on (69, 47).
            val bottom = when { !dual -> 12.55f; row == 0 -> 12f; else -> 47f }
            for (i in 0..3) {
                val barHeight = when {
                    !dual -> AppleDuoGlyphs.singleHeights[i]
                    row == 0 -> IOS_DUAL_UPPER_H[i]
                    else -> 25f
                }
                val barY = center + (bottom - barHeight * .5f) * barUnit
                val x = 50f + (i - 1.5f) * spacing
                val y = barY + (dotY - barY) * progress
                val halfHeight = barHeight * .5f * barUnit * (1f - shape) + radius * shape
                pen(tint, alpha = if (i < strength) 1f else fade)
                drawRoundRect(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight,
                    halfWidth, halfWidth, paint)
            }
        }
    }

    /** 138 x 94 iOS signal block, with independent per-SIM fill. */
    private fun Canvas.stackedSignal(primary: Int, secondary: Int, s: Float, halfBar: Float, inactiveAlpha: Float) {
        val upperBottom = 59f * s
        val lowerTop = 69f * s
        val lowerBottom = 94f * s
        for (i in 0..3) {
            val cx = (12f + i * 38f) * s
            val uh = IOS_DUAL_UPPER_H[i] * s
            pen(tint, alpha = if (i < primary) 1f else inactiveAlpha)
            iosBarRect.set(cx - halfBar, upperBottom - uh, cx + halfBar, upperBottom)
            drawRoundRect(iosBarRect, halfBar, halfBar, paint)

            pen(tint, alpha = if (i < secondary) 1f else inactiveAlpha)
            iosBarRect.set(cx - halfBar, lowerTop, cx + halfBar, lowerBottom)
            drawRoundRect(iosBarRect, halfBar, halfBar, paint)
        }
    }

    private fun Canvas.duoFan(strength: Int, y: Float, k: Float, fade: Float, visibility: Float) {
        val tier = (strength.coerceIn(0, 4) * 3 + 2) / 4
        val w = config.wifiStroke / 100f
        at(50f, y, k) {
            translate(0f, -15.5f)
            pen(tint, 7.03f * w, if (tier >= 3) visibility else fade * visibility)
            drawPath(AppleDuoGlyphs.outer, paint)
            pen(tint, 6.47f * w, if (tier >= 2) visibility else fade * visibility)
            drawPath(AppleDuoGlyphs.inner, paint)
            pen(tint, alpha = if (tier >= 1) visibility else fade * visibility)
            drawPath(AppleDuoGlyphs.tip, paint)
        }
    }

    private fun Canvas.duoLabel(value: String, y: Float, visibility: Float) {
        val ink = (tint and 0x00FFFFFF) or ((Color.alpha(tint) * visibility).toInt() shl 24)
        val k = min(config.networkScale / 100f, (99.8f - y) / 11.5f)
        if (value != "5G" && value != "4G") {
            networkLabel(value, 50f, y, 28f * k, ink, 49f * k)
            return
        }
        val w = config.networkWeight / 850f
        at(50f, y, k) {
            scale(1f, .918f)
            translate(-18.75f, -10.88f)
            pen(ink, 4.85f * w)
            drawPath(if (value == "4G") AppleDuoGlyphs.four else AppleDuoGlyphs.five, paint)
            drawPath(AppleDuoGlyphs.g, paint)
        }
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
        val mask = ios26PartMask
        val gapScale = config.iconGap / 100f
        val gap = Ios26Metrics.GAP * gapScale
        var cursorX = if (mask == PART_ALL) Ios26Metrics.PAD_LEFT * gapScale else 0f

        // 1. Signal cluster (scaled by signalScale & signalStroke, dynamically reserving horizontal width).
        if ((mask and PART_SIGNAL) != 0 && config.sim != SimMode.NONE) {
            val sigK = config.signalScale / 100f
            val sigW = Ios26Metrics.signalWidth(config.signalScale)
            val barW = 24f * s * (config.signalStroke / 100f).coerceIn(0.65f, 1.32f)
            val halfBar = barW * 0.5f
            val primary = rows.first ?: 0
            val secondary = rows.second
            val sigSave = save()
            translate(cursorX, 50f)
            scale(sigK, sigK)
            translate(0f, -50f)
            if (secondary != null) {
                stackedSignal(primary, secondary, s, halfBar, inactiveAlpha)
            } else {
                val bottom = 94f * s
                for (i in 0..3) {
                    val cx = (12f + i * 38f) * s
                    val h = IOS_SINGLE_H[i] * s
                    pen(tint, alpha = if (i < primary) 1f else inactiveAlpha)
                    iosBarRect.set(cx - halfBar, bottom - h, cx + halfBar, bottom)
                    drawRoundRect(iosBarRect, halfBar, halfBar, paint)
                }
            }
            restoreToCount(sigSave)
            cursorX += sigW + gap
        }

        // 2. iOS 26 3-tier Wi-Fi, Personal Hotspot links, or cellular network text (each independently scaled & weighted).
        if ((mask and PART_NETWORK) != 0 && showNetworkSlot) {
            val netSlotW = ios26NetSlotWidth
            val netCx = cursorX + netSlotW * 0.5f
            val wifiStrength = state.radio.wifi
            if (wifiStrength != null && state.radio.wifiHotspot) {
                drawHotspot(netCx, 50f, 1.06f * (config.wifiScale / 100f), strength = wifiStrength)
            } else if (wifiStrength != null) {
                val tier = ((wifiStrength.coerceIn(0, 4) * 3 + 2) / 4).coerceIn(0, 3)
                val wifiK = config.wifiScale / 100f
                val strokeScale = 0.45f + 0.55f * (config.wifiStroke / 100f)
                val saved = save()
                translate(netCx, 50f)
                scale(wifiK, wifiK)
                translate(-Ios26Metrics.NET_W * 0.5f, -50f)
                pen(tint, 20.0f * s * strokeScale, if (tier >= 3) 1f else inactiveAlpha)
                drawArc(iosWifiOuterArc, 227.7f, 84.6f, false, paint)
                pen(tint, 19.4f * s * strokeScale, if (tier >= 2) 1f else inactiveAlpha)
                drawArc(iosWifiMidArc, 228.5f, 83.0f, false, paint)
                pen(tint, alpha = if (tier >= 1) 1f else inactiveAlpha)
                drawPath(iosWifiWedge, paint)
                restoreToCount(saved)
            } else {
                val netK = config.networkScale / 100f
                val textLimit = (netSlotW - IOS26_NET_TEXT_SIDE_PAD * netK)
                    .coerceAtLeast(Ios26Metrics.NET_W * netK)
                networkLabel(
                    state.radio.network,
                    netCx,
                    50f,
                    IOS26_NET_TEXT_SIZE * netK,
                    tint,
                    textLimit
                )
            }
            cursorX += netSlotW + gap
        }

        // 3. iOS 26 borderless solid-fill continuous-corner battery (scaled by batteryScale; digits & bolt also independent).
        if ((mask and PART_BATTERY) == 0) return@with
        val batK = config.batteryScale / 100f
        val boltK = config.boltScale / 100f
        val boltThickK = config.boltStroke / 100f
        val bodyW = 180f * s
        val pct = state.battery.coerceIn(0, 100)
        val fillColor = batteryColor
        val coloredStatus = config.statusColors && fillColor != tint
        val trackColor = if (coloredStatus && darkBg) fillColor else tint
        val effectiveTrackAlpha = if (coloredStatus) (if (darkBg) 0.34f else 0.28f) else trackAlpha
        val digitColor = if (isBrightColor(fillColor)) 0xFF0B0D14.toInt() else Color.WHITE

        val batSave = save()
        translate(cursorX, 50f)
        scale(batK, batK)
        translate(0f, -50f)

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
            val boltExtra = (boltK * boltThickK - 1f).coerceAtLeast(0f)
            val textX = if (charging) bodyW * (0.435f - boltExtra * 0.055f) else bodyW * 0.5f
            val textLimit = if (charging) bodyW * (0.58f - boltExtra * 0.12f) else bodyW * 0.78f
            label(digits, textX, 51f, digitSize, digitColor, textLimit, config.textWeight)
            if (charging) {
                val boltX = bodyW * (if (threeDigits) 0.84f else 0.815f)
                val bScale = (if (threeDigits) 0.82f else 0.96f) * boltK
                val bSave = save()
                translate(boltX, 50f)
                scale(bScale * boltThickK, bScale)
                pen(digitColor)
                drawPath(iosBolt, paint)
                restoreToCount(bSave)
            }
        } else if (charging) {
            val bScale = 1.18f * boltK
            val bSave = save()
            translate(bodyW * 0.5f, 50f)
            scale(bScale * boltThickK, bScale)
            pen(digitColor)
            drawPath(iosBolt, paint)
            restoreToCount(bSave)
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
        internal const val PART_SIGNAL = 1
        internal const val PART_NETWORK = 2
        internal const val PART_BATTERY = 4
        internal const val PART_ALL = PART_SIGNAL or PART_NETWORK or PART_BATTERY

        // Only read by Canvas. Mutable Wi-Fi bands, PathMeasure and scratch paths stay per host.
        private val defaultTypeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        private val typefaceCache = SparseArray<Typeface>()
        private val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private const val IOS26_NET_TEXT_SIZE = 90f
        private const val IOS26_NET_TEXT_SIDE_PAD = 8f
        private const val IOS26_NET_TEXT_MAX_MULTIPLIER = 3.2f
        private const val FIVE_GA_GAP_RATIO = 0.03f
        private const val FIVE_GA_SUB_SCALE = 0.72f

        private fun isFiveGaLabel(value: String): Boolean =
            value.equals("5GA", ignoreCase = true) || value.equals("5G-A", ignoreCase = true)

        private fun resolveTypeface(weight: Int, isIos26: Boolean): Typeface {
            val normalized = StyleSettings.normalizeWeight(weight)
            val key = if (isIos26) normalized else normalized + 1000
            synchronized(typefaceCache) {
                typefaceCache.get(key)?.let { return it }
                val tf = if (!isIos26 && normalized == 900) {
                    defaultTypeface
                } else {
                    Typeface.create(Typeface.DEFAULT, normalized, false)
                }
                typefaceCache.put(key, tf)
                return tf
            }
        }

        private fun measureIos26NetworkTextWidth(value: String, size: Float, fontWeight: Int): Float {
            if (value.isEmpty() || size <= 0f) return 0f
            synchronized(measurePaint) {
                measurePaint.typeface = resolveTypeface(fontWeight, isIos26 = true)
                if (!isFiveGaLabel(value)) {
                    measurePaint.textSize = size
                    return measurePaint.measureText(value)
                }
                measurePaint.textSize = size
                val wMain = measurePaint.measureText("5G")
                val gap = size * FIVE_GA_GAP_RATIO
                measurePaint.textSize = size * FIVE_GA_SUB_SCALE
                val wSub = measurePaint.measureText("A")
                return wMain + gap + wSub
            }
        }

        /**
         * Dynamic horizontal slot width for iOS 26 network indicator in 100u design space.
         * Keeps Wi-Fi / short labels (5G, 4G) at the standard slot width while expanding for
         * 5GA and custom mapped labels so "5G" and "5GA" share the exact same font size & baseline.
         */
        internal fun ios26NetworkSlotWidth(config: StyleSettings, radio: RadioState): Float {
            val baseW = Ios26Metrics.networkSlotWidth(
                config.wifiScale,
                if (config.showNetworkLabel) config.networkScale else config.wifiScale
            )
            if (radio.wifi != null || !config.showNetworkLabel) return baseW
            val netK = config.networkScale / 100f
            val textW = measureIos26NetworkTextWidth(radio.network, IOS26_NET_TEXT_SIZE * netK, config.networkWeight)
            val desiredW = (textW + IOS26_NET_TEXT_SIDE_PAD * netK)
                .coerceAtMost(Ios26Metrics.NET_W * netK * IOS26_NET_TEXT_MAX_MULTIPLIER)
            return maxOf(baseW, desiredW)
        }

        internal fun aspectFor(
            config: CombinedStatusConfig,
            radio: RadioState,
            hideNetwork: Boolean = false
        ): Float {
            val showNet = config.showsNetworkSlot(radio.wifi != null, hideNetwork)
            val netW = if (config.style == CombinedStyle.IOS26 && showNet) {
                ios26NetworkSlotWidth(config.active, radio)
            } else {
                null
            }
            return config.aspect(showNetwork = showNet, networkSlotWidthOverride = netW)
        }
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
        // Prebuilt interlocking double-ring Personal Hotspot links (3-4-5 crossing at x=0, y=±20,
        // crisp negative-space breaks at the under-passing crossings with zero saveLayer allocation).
        private val hotspotLeftLink = Path().apply {
            moveTo(-22f, 25f)
            lineTo(-25f, 25f)
            arcTo(-50f, -25f, 0f, 25f, 90f, 180f, false)
            lineTo(-15f, -25f)
            arcTo(-40f, -25f, 10f, 25f, -90f, 98f, false)
        }
        private val hotspotRightLink = Path().apply {
            moveTo(22f, -25f)
            lineTo(25f, -25f)
            arcTo(0f, -25f, 50f, 25f, -90f, 180f, false)
            lineTo(15f, 25f)
            arcTo(-10f, -25f, 40f, 25f, 90f, 98f, false)
        }

        const val DROP_MS = 300
        private val IOS_DUAL_UPPER_H = floatArrayOf(30f, 39f, 49f, 59f)
        private val IOS_SINGLE_H = floatArrayOf(34f, 52f, 72f, 92f)
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Drawable opacity") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
