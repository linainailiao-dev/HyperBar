package com.hyperlyric.status.combinedstatus.renderer

import android.graphics.Path
import androidx.core.graphics.PathParser
import com.hyperlyric.status.combinedstatus.model.StyleSettings

/** One short pass over the existing charge, followed by a pause with no frame callbacks. */
internal class DuoChargeSweep(private val start: Long) {
    var phase = 0f
        private set

    fun advance(now: Long): Long {
        val elapsed = (now - start) % 2800L
        phase = (elapsed / 1800f).coerceAtMost(1f)
        return if (elapsed < 1800L) 32L else 2800L - elapsed
    }
}

/** Same 100-unit grid as the preview. Reused by a single drawable, never shared across hosts. */
internal class AppleDuoLayout {
    var topHalf = 0f
        private set
    var digitAlpha = 0f
        private set
    var boltAlpha = 0f
        private set
    var boltScale = 0f
        private set
    var boltX = 50f
        private set
    var soloY = 50f
        private set
    var digitScale = 1f
        private set
    var boltWidth = 0f
        private set
    var topY = 11f
        private set
    var offset = 0f
        private set
    var start = 150f
        private set
    var track = 240f
        private set
    var sweep = 0f
        private set
    var centerY = 50f
        private set

    fun update(
        c: StyleSettings, battery: Int, charging: Boolean, closure: Float = 0f,
        numberProgress: Float = if (c.numbers) 1f else 0f,
        boltProgress: Float = if (charging && c.bolt) 1f else 0f
    ) {
        val power = battery.coerceIn(0, 100)
        // Extend both ends towards six o’clock without changing the indicated charge.
        start = 150f - 60f * closure
        track = 240f + 120f * closure
        sweep = track * power / 100f
        offset = (c.iconGap - 100) * .08f
        // Reserve space before drawing the bolt; release it after the outgoing glyph fades.
        val boltOpening = (boltProgress / .82f).coerceIn(0f, 1f)
        boltAlpha = ((boltProgress - .18f) / .82f).coerceIn(0f, 1f)
        val reserved = c.boltScale / 100f * boltOpening
        boltWidth = reserved * (c.boltStroke / 100f)
        boltScale = reserved * (.62f + .38f * boltAlpha)
        // Open the rim before the digits emerge; keep the bolt visible when they recede.
        val opening = (numberProgress / .82f).coerceAtMost(1f)
        digitAlpha = ((numberProgress - .18f) / .82f).coerceIn(0f, 1f)
        val textScale = c.textScale / 100f
        val boltHeight = maxOf(1f, reserved)
        topY = 11f * (boltHeight + (maxOf(boltHeight, textScale) - boltHeight) * opening)
        val base = when {
            power == 100 -> 28.3f
            power < 10 -> 14f
            else -> 23.9f
        }
        // Leave a little of both shoulders even with 100%, a bolt and large text.
        val fitted = minOf(textScale, (40f - 6.8f * boltWidth) / base)
        digitScale = fitted * (if (power == 100) .86f else 1f) * minOf(opening, .62f + .38f * digitAlpha)
        val boltOnly = 11f * boltWidth
        val withDigits = base * fitted + 6.8f * boltWidth
        topHalf = boltOnly + (withDigits - boltOnly) * opening
        boltX = 50f + (withDigits - 10f * boltWidth) * opening
        val occupied = maxOf(opening, boltOpening)
        centerY = 50f + 1.65f * occupied * (1f - closure)
        soloY = 50f + 4f * occupied
    }

    /** Keep the two rows inside the bottom opening even at maximum size and spacing. */
    fun dotsScale(c: StyleSettings, dual: Boolean): Float {
        val radius = 4.06f * kotlin.math.sqrt(c.signalStroke / 100f)
        val extent = if (dual) 6.12f + radius else radius
        return minOf(c.signalScale / 100f, (99.8f - 83.21f - offset) / extent)
    }
}

/** Vector masters from the approved preview. Initialized only when Duo is first drawn. */
internal object AppleDuoGlyphs {
    private fun path(data: String): Path = requireNotNull(PathParser.createPathFromPathData(data)).apply {
        fillType = Path.FillType.EVEN_ODD
    }

    val digits = arrayOf(
        path("M8 2.55C.15 2.55 .15 17.45 8 17.45S15.85 2.55 8 2.55Z"), // 0
        path("M4.2 5.6L9.3 2.55V17.45"), // 1
        path("M2.55 6.3C3.8 .35 13.6 1.52 13.05 7Q12.98 9.08 9.9 11.5L2.65 17.45H13.45"), // 2
        path("M2.95 5.18C5.6 .55 13.12 2.5 12.6 6.2Q12.3 9.56 7.48 9.56C15.62 9.09 15.27 17.45 7.97 17.45Q4.3 17.45 2.55 14.56"), // 3
        path("M8.7 17.45V16.1H2.45Q-.65 16.1-.65 13.38Q-.65 12.25.32 10.72L6.28 1.95C7.35 .34 8.61 0 10.17 0C12.6 0 13.76 1.2 13.76 3.76V12.13H14.53Q16.74 12.13 16.74 14.08Q16.74 16.1 14.53 16.1H13.76V17.45C13.76 20.81 8.7 20.81 8.7 17.45ZM8.8 12.1L8.9 5.21L4.78 12.1Z"), // 4
        path("M12.57 2.74H3.76L3.16 9.94C6.55 6.92 13.6 7.92 13.32 12.48C13.01 18.57 5.16 18.73 2.69 15.04"), // 5
        path("M12.42 4.6C9.65 .57 1.95 1.74 2.66 11.3C2.66 19.47 13.6 19.18 13.29 12.81C13.29 7.73 5.35 6.28 2.76 11.32"), // 6
        path("M2.3 2.85H13.72L6.5 17.45"), // 7
        path("M8 0C16.76 0 18.17 7.37 12.45 9.29C18.62 11.02 17.66 19.99 8 19.99S-2.62 11.02 3.55 9.29C-2.17 7.37-.76 0 8 0ZM8 3.66C4.69 3.66 4.69 7.9 8 7.9C11.31 7.9 11.31 3.66 8 3.66ZM8 11.15C4.35 11.15 4.35 16.11 8 16.11S11.65 11.15 8 11.15Z"), // 8
        path("M3.67 15.4C6.54 19.52 14.06 18.13 13.33 8.7C13.33 .58 2.46 .71 2.7 7.16C2.7 12.24 10.72 13.69 13.2 8.68"), // 9
    )
    val bolt = path("M8.4 0C9.3-.5 10 .13 9.75 1L7.95 7.52H13.3Q14.9 7.55 13.76 9.15L5.3 20.2Q3.8 21.2 4.2 19.1L6.02 12.03H.8Q-.71 12 .28 10.69Z")
    val four = path("M11.83 19.94V1.91H10.02L1.23 14.21H15.12")
    val five = path("M12.32 1.85H2.7L1.99 10.6C5.7 6.63 13.46 8.12 13.48 14.35C13.47 20.92 4.2 22.45 1.58 16.45")
    val g = path("M35.36 6.33C32.84 .32 24.38 .38 21.91 6.07C19.1 12.36 21.59 19.98 28.43 19.98C33.06 19.98 35.83 16.7 35.83 12.1H29.5")
    val outer = path("M-17.85 9.78Q0 -4.59 17.85 9.78")
    val inner = path("M-10.9 17.38Q0 8.78 10.9 17.38")
    val tip = path("M-6.28 22.88Q0 18.48 6.28 22.88Q7.57 23.86 6.56 25.15L2.22 29.87Q0 31.69-2.22 29.87L-6.56 25.15Q-7.57 23.86-6.28 22.88Z")
    val singleHeights = floatArrayOf(14.45f, 17.85f, 21.85f, 25.1f)
}
