package com.hyperlyric.status.lyric.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** Both wings share one delayed VSync callback on the UI thread, including after toggling one wing. */
private object IslandFrameClock : Choreographer.FrameCallback {
    private val clients = ArrayList<Runnable>(2)
    private const val INTERVAL_MS = 42L

    fun start(client: Runnable) {
        if (client in clients) return
        clients.add(client)
        if (clients.size == 1) Choreographer.getInstance().postFrameCallbackDelayed(this, INTERVAL_MS)
    }

    fun stop(client: Runnable) {
        if (clients.remove(client) && clients.isEmpty()) Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        for (i in clients.lastIndex downTo 0) clients[i].run()
        if (clients.isNotEmpty()) Choreographer.getInstance().postFrameCallbackDelayed(this, INTERVAL_MS)
    }
}

/**
 * Lightweight zero-XML album cover thumbnail for the Left Super Island lyric capsule.
 * Supports HyperOS rounded-square style as well as slowly spinning circular vinyl style.
 */
class AlbumCoverThumbView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var bitmap: Bitmap? = null
    private var accentColor: Int = DEFAULT_ACCENT
    private var squareStyle: Boolean = false
    private var playing: Boolean = false
    private var screenInteractive: Boolean = true
    private var rotationDeg: Float = 0f
    private var lastFrameMs: Long = 0L
    private var running: Boolean = false

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
        color = Color.argb(56, 255, 255, 255)
    }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }
    private val clipPath = Path()
    private val boundsRect = RectF()
    private val rimRect = RectF()
    private var lastShaderW = 0
    private var lastShaderColor = 0

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running || !isShown || windowVisibility != VISIBLE || !isAttachedToWindow || !screenInteractive) {
                updateSpinLoop()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dtSec = if (lastFrameMs > 0L) ((now - lastFrameMs).coerceIn(0L, 100L) / 1000f) else 0f
            lastFrameMs = now
            rotationDeg = (rotationDeg + dtSec * 32f) % 360f
            invalidate()
        }
    }

    fun setMediaArtwork(bmp: Bitmap?, accent: Int) {
        val changed = (bitmap !== bmp || accentColor != accent)
        bitmap = bmp
        accentColor = accent
        if (changed) {
            lastShaderW = 0
            invalidate()
        }
    }

    fun setSquareStyle(square: Boolean) {
        if (squareStyle == square) return
        squareStyle = square
        if (square) rotationDeg = 0f
        updateSpinLoop()
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        updateSpinLoop()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        updateSpinLoop()
    }

    private fun updateSpinLoop() {
        val shouldSpin = !squareStyle && playing && screenInteractive && isAttachedToWindow && isShown && windowVisibility == VISIBLE
        if (shouldSpin && !running) {
            running = true
            lastFrameMs = SystemClock.uptimeMillis()
            IslandFrameClock.start(frameRunnable)
        } else if (!shouldSpin && running) {
            running = false
            IslandFrameClock.stop(frameRunnable)
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateSpinLoop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateSpinLoop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSpinLoop()
    }

    override fun onDetachedFromWindow() {
        running = false
        IslandFrameClock.stop(frameRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        boundsRect.set(0f, 0f, w, h)
        val radius = if (squareStyle) (w * 0.28f) else (w * 0.5f)

        clipPath.reset()
        clipPath.addRoundRect(boundsRect, radius, radius, Path.Direction.CW)

        val save = canvas.save()
        canvas.clipPath(clipPath)
        if (!squareStyle && rotationDeg != 0f) {
            canvas.rotate(rotationDeg, w * 0.5f, h * 0.5f)
        }

        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            canvas.drawBitmap(bmp, null, boundsRect, bitmapPaint)
        } else {
            if (lastShaderW != width || lastShaderColor != accentColor) {
                lastShaderW = width
                lastShaderColor = accentColor
                val darkAccent = Color.rgb(
                    (Color.red(accentColor) * 0.42f).roundToInt(),
                    (Color.green(accentColor) * 0.42f).roundToInt(),
                    (Color.blue(accentColor) * 0.42f).roundToInt()
                )
                bgPaint.shader = LinearGradient(0f, 0f, w, h, accentColor, darkAccent, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(boundsRect, bgPaint)
            drawMiniMusicNote(canvas, w, h)
        }
        canvas.restoreToCount(save)

        val halfStroke = rimPaint.strokeWidth * 0.5f
        rimRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        canvas.drawRoundRect(rimRect, radius, radius, rimPaint)
    }

    private fun drawMiniMusicNote(canvas: Canvas, w: Float, h: Float) {
        // Crisp minimalist eighth-note vector icon centered in thumbnail
        val cx = w * 0.44f
        val cy = h * 0.64f
        val r = w * 0.13f
        canvas.drawCircle(cx, cy, r, notePaint)
        notePaint.strokeWidth = (w * 0.095f).coerceAtLeast(1.3f * density)
        val stemX = cx + r * 0.72f
        val stemTop = h * 0.25f
        canvas.drawLine(stemX, cy, stemX, stemTop, notePaint)
        canvas.drawLine(stemX, stemTop, stemX + w * 0.19f, stemTop + h * 0.08f, notePaint)
    }

    companion object {
        private const val DEFAULT_ACCENT = 0xFFFFB240.toInt()
    }
}

/**
 * Lightweight 4-bar HyperOS-style animated music equalizer waveform for the right wing
 * of the Left Super Island lyric capsule. Automatically halts when paused, hidden, or screen-off.
 */
class AudioWaveView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var accentColor: Int = 0xFFFFB240.toInt()
    private var playing: Boolean = false
    private var screenInteractive: Boolean = true
    private var running: Boolean = false
    private var startMs: Long = SystemClock.uptimeMillis()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accentColor
    }
    private val barRect = RectF()

    private val frequencies = floatArrayOf(5.1f, 3.9f, 5.8f, 4.4f)
    private val phases = floatArrayOf(0.2f, 1.7f, 0.9f, 2.6f)

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running || !isShown || windowVisibility != VISIBLE || !isAttachedToWindow || !screenInteractive) {
                updateAnimLoop()
                return
            }
            invalidate()
        }
    }

    fun setAccentColor(color: Int) {
        if (accentColor == color) return
        accentColor = color
        barPaint.color = color
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        updateAnimLoop()
        invalidate()
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        updateAnimLoop()
    }

    private fun updateAnimLoop() {
        val shouldRun = playing && screenInteractive && isAttachedToWindow && isShown && windowVisibility == VISIBLE
        if (shouldRun && !running) {
            running = true
            startMs = SystemClock.uptimeMillis()
            IslandFrameClock.start(tickRunnable)
        } else if (!shouldRun && running) {
            running = false
            IslandFrameClock.stop(tickRunnable)
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimLoop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimLoop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimLoop()
    }

    override fun onDetachedFromWindow() {
        running = false
        IslandFrameClock.stop(tickRunnable)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (14f * density).roundToInt()
        val h = (12f * density).roundToInt()
        setMeasuredDimension(
            resolveSize(w, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barCount = 4
        val barW = (1.9f * density).coerceAtLeast(2f)
        val gap = (1.6f * density).coerceAtLeast(1.5f)
        val totalW = barCount * barW + (barCount - 1) * gap
        val startX = (w - totalW) * 0.5f
        val minH = (2.6f * density).coerceAtMost(h * 0.35f)
        val maxH = h * 0.92f
        val tSec = (SystemClock.uptimeMillis() - startMs) / 1000f

        for (i in 0 until barCount) {
            val amp = if (playing && running) {
                val wave1 = sin((tSec * frequencies[i] + phases[i]).toDouble()).toFloat()
                val wave2 = sin((tSec * (frequencies[i] * 0.53f) + phases[i] * 1.9f).toDouble()).toFloat()
                ((wave1 * 0.65f + wave2 * 0.35f) * 0.5f + 0.5f).coerceIn(0f, 1f)
            } else {
                0.15f
            }
            val barH = minH + (maxH - minH) * amp
            val x = startX + i * (barW + gap)
            val top = (h - barH) * 0.5f
            barPaint.alpha = if (playing) (180 + (75 * amp).roundToInt()).coerceIn(180, 255) else 120
            barRect.set(x, top, x + barW, top + barH)
            val r = barW * 0.5f
            canvas.drawRoundRect(barRect, r, r, barPaint)
        }
    }
}
