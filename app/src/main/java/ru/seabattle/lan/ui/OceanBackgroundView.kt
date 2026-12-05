package ru.seabattle.lan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class OceanBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Bubble(var xFrac: Float, var yFrac: Float, val radius: Float, val speed: Float, val alpha: Int)

    private val bubbles = List(22) {
        Bubble(
            xFrac = Random.nextFloat(),
            yFrac = Random.nextFloat(),
            radius = Random.nextFloat() * 4.5f + 2f,
            speed = Random.nextFloat() * 0.025f + 0.012f,
            alpha = Random.nextInt(30, 85)
        )
    }

    private val bgPaint = Paint()
    private val radarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 56, 189, 248)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val radarSweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wavePaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(36, 14, 165, 233)
        style = Paint.Style.FILL
    }
    private val wavePaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(28, 20, 184, 166)
        style = Paint.Style.FILL
    }
    private val waveLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 125, 211, 252)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val blipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 56, 189, 248)
        style = Paint.Style.FILL
    }

    private val wavePath = Path()
    private var lastFrameMs = SystemClock.uptimeMillis()
    private var radarCenterX = 0f
    private var radarCenterY = 0f
    private var radarRadius = 0f
    private var running = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.parseColor("#040D1B"),
                Color.parseColor("#081F3A"),
                Color.parseColor("#0A2C4F"),
                Color.parseColor("#05162B")
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        radarCenterX = w * 0.5f
        radarCenterY = h * 0.24f
        radarRadius = min(w, h) * 0.44f
        radarSweepPaint.shader = SweepGradient(
            radarCenterX,
            radarCenterY,
            intArrayOf(
                Color.argb(0, 56, 189, 248),
                Color.argb(0, 56, 189, 248),
                Color.argb(46, 56, 189, 248),
                Color.argb(0, 56, 189, 248)
            ),
            floatArrayOf(0f, 0.72f, 0.99f, 1f)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrameMs = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(0L, 64L)) / 1000f
        lastFrameMs = now
        val timeSec = now / 1000f

        // 1. Deep ocean vertical gradient
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. Subtle tactical radar rings & sweeping beam
        canvas.drawCircle(radarCenterX, radarCenterY, radarRadius * 0.35f, radarRingPaint)
        canvas.drawCircle(radarCenterX, radarCenterY, radarRadius * 0.68f, radarRingPaint)
        canvas.drawCircle(radarCenterX, radarCenterY, radarRadius, radarRingPaint)
        canvas.drawLine(radarCenterX - radarRadius, radarCenterY, radarCenterX + radarRadius, radarCenterY, radarRingPaint)
        canvas.drawLine(radarCenterX, radarCenterY - radarRadius, radarCenterX, radarCenterY + radarRadius, radarRingPaint)

        val sweepDeg = (timeSec * 38f) % 360f
        canvas.save()
        canvas.rotate(sweepDeg, radarCenterX, radarCenterY)
        canvas.drawCircle(radarCenterX, radarCenterY, radarRadius, radarSweepPaint)
        canvas.restore()

        // Pulsing sonar blips
        val blipPulse = (sin(timeSec * 2.8f) * 0.5f + 0.5f)
        blipPaint.alpha = (40 + blipPulse * 130).toInt()
        canvas.drawCircle(radarCenterX + radarRadius * 0.42f, radarCenterY - radarRadius * 0.28f, 4.5f + blipPulse * 3f, blipPaint)
        blipPaint.alpha = (40 + (1f - blipPulse) * 110).toInt()
        canvas.drawCircle(radarCenterX - radarRadius * 0.5f, radarCenterY + radarRadius * 0.22f, 4f + (1f - blipPulse) * 2.5f, blipPaint)

        // 3. Rolling animated ocean waves at bottom
        drawWave(canvas, w, h, h * 0.80f, 22f, 1.8f, timeSec * 1.1f, wavePaint2, drawCrest = false)
        drawWave(canvas, w, h, h * 0.87f, 18f, 2.3f, -timeSec * 1.45f, wavePaint1, drawCrest = true)

        // 4. Rising ambient sea bubbles / light motes
        for (b in bubbles) {
            b.yFrac -= b.speed * dt
            if (b.yFrac < -0.05f) {
                b.yFrac = 1.05f
                b.xFrac = Random.nextFloat()
            }
            val driftX = sin((timeSec * 1.5f + b.yFrac * 8f).toDouble()).toFloat() * 10f
            bubblePaint.alpha = b.alpha
            canvas.drawCircle(b.xFrac * w + driftX, b.yFrac * h, b.radius, bubblePaint)
        }

        if (running && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawWave(
        canvas: Canvas,
        w: Float,
        h: Float,
        baseY: Float,
        amp: Float,
        cycles: Float,
        phase: Float,
        fillPaint: Paint,
        drawCrest: Boolean
    ) {
        wavePath.reset()
        val steps = 28
        wavePath.moveTo(0f, h)
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val x = frac * w
            val y = baseY + sin((frac * cycles * 2f * PI + phase).toDouble()).toFloat() * amp +
                cos((frac * cycles * 1.3f * PI - phase * 0.7f).toDouble()).toFloat() * (amp * 0.35f)
            if (i == 0) {
                wavePath.lineTo(x, y)
            } else {
                wavePath.lineTo(x, y)
            }
        }
        wavePath.lineTo(w, h)
        wavePath.close()
        canvas.drawPath(wavePath, fillPaint)

        if (drawCrest) {
            wavePath.reset()
            for (i in 0..steps) {
                val frac = i.toFloat() / steps
                val x = frac * w
                val y = baseY + sin((frac * cycles * 2f * PI + phase).toDouble()).toFloat() * amp +
                    cos((frac * cycles * 1.3f * PI - phase * 0.7f).toDouble()).toFloat() * (amp * 0.35f)
                if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
            }
            canvas.drawPath(wavePath, waveLinePaint)
        }
    }
}
