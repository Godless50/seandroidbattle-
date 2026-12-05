package ru.seabattle.lan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import ru.seabattle.lan.model.Board
import ru.seabattle.lan.model.CellState
import ru.seabattle.lan.model.ShotOutcome
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class BoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Particle(
        var x: Float,
        var y: Float,
        val vx: Float,
        val vy: Float,
        val radius: Float,
        val color: Int,
        val bornMs: Long,
        val lifeMs: Long
    )

    private data class Ripple(
        val cellX: Int,
        val cellY: Int,
        val color: Int,
        val bornMs: Long,
        val lifeMs: Long,
        val maxRadiusScale: Float
    )

    var board: Board = Board()
        set(value) {
            field = value
            invalidate()
        }

    var showShips: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var highlightActiveTurn: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var interactive: Boolean = true
    var onCellClick: ((Int, Int) -> Unit)? = null

    private val colLabels = arrayOf("А", "Б", "В", "Г", "Д", "Е", "Ж", "З", "И", "К")

    private val particles = mutableListOf<Particle>()
    private val ripples = mutableListOf<Ripple>()
    private var shakeUntilMs = 0L
    private var shakeIntensity = 0f
    private var attached = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 56, 189, 248)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 56, 189, 248)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val activeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BAE6FD")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val shipHullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0284C7")
        style = Paint.Style.FILL
    }
    private val shipDeckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val shipStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
    }
    private val sunkHullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7F1D1D")
        style = Paint.Style.FILL
    }
    private val sunkStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F87171")
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
    }
    private val hitBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 180, 50, 20)
        style = Paint.Style.FILL
    }
    private val fireCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FACC15")
        style = Paint.Style.FILL
    }
    private val hitCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5722")
        style = Paint.Style.STROKE
        strokeWidth = 4.8f
        strokeCap = Paint.Cap.ROUND
    }
    private val missRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 186, 230, 253)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val missDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        style = Paint.Style.FILL
    }
    private val lastShotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE047")
        style = Paint.Style.STROKE
        strokeWidth = 3.8f
    }
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var gridLeft = 0f
    private var gridTop = 0f
    private var cellSize = 0f
    private val rect = RectF()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        attached = false
        super.onDetachedFromWindow()
    }

    fun triggerShotEffect(x: Int, y: Int, outcome: ShotOutcome, sunkCells: List<Pair<Int, Int>> = emptyList()) {
        val now = SystemClock.uptimeMillis()
        when (outcome) {
            ShotOutcome.MISS -> {
                ripples.add(Ripple(x, y, Color.parseColor("#7DD3FC"), now, 650L, 1.35f))
                spawnParticles(x, y, 10, intArrayOf(Color.parseColor("#E0F2FE"), Color.parseColor("#38BDF8")), 480L, 1.0f)
            }
            ShotOutcome.HIT -> {
                ripples.add(Ripple(x, y, Color.parseColor("#FB923C"), now, 550L, 1.45f))
                spawnParticles(
                    x, y, 18,
                    intArrayOf(Color.parseColor("#FACC15"), Color.parseColor("#F97316"), Color.parseColor("#EF4444")),
                    620L, 1.35f
                )
                shakeUntilMs = now + 220L
                shakeIntensity = 6f
            }
            ShotOutcome.SUNK -> {
                val targets = if (sunkCells.isNotEmpty()) sunkCells else listOf(Pair(x, y))
                for ((sx, sy) in targets) {
                    ripples.add(Ripple(sx, sy, Color.parseColor("#EF4444"), now, 780L, 1.75f))
                    spawnParticles(
                        sx, sy, 16,
                        intArrayOf(Color.parseColor("#FEF08A"), Color.parseColor("#F97316"), Color.parseColor("#DC2626")),
                        800L, 1.65f
                    )
                }
                shakeUntilMs = now + 420L
                shakeIntensity = 12f
            }
            ShotOutcome.ALREADY_SHOT -> Unit
        }
        invalidate()
    }

    fun triggerPlaceRipple(cells: List<Pair<Int, Int>>) {
        val now = SystemClock.uptimeMillis()
        for ((x, y) in cells) {
            ripples.add(Ripple(x, y, Color.parseColor("#38BDF8"), now, 420L, 1.15f))
        }
        invalidate()
    }

    private fun spawnParticles(cellX: Int, cellY: Int, count: Int, colors: IntArray, lifeMs: Long, speedScale: Float) {
        if (cellSize <= 0f) return
        val cx = gridLeft + cellX * cellSize + cellSize / 2f
        val cy = gridTop + cellY * cellSize + cellSize / 2f
        val now = SystemClock.uptimeMillis()
        repeat(count) {
            val angle = Random.nextDouble(0.0, Math.PI * 2.0)
            val speed = (Random.nextFloat() * 1.4f + 0.45f) * cellSize * speedScale
            particles.add(
                Particle(
                    x = cx,
                    y = cy,
                    vx = (cos(angle) * speed).toFloat(),
                    vy = (sin(angle) * speed).toFloat(),
                    radius = Random.nextFloat() * (cellSize * 0.12f) + cellSize * 0.05f,
                    color = colors[Random.nextInt(colors.size)],
                    bornMs = now,
                    lifeMs = lifeMs + Random.nextLong(-100L, 140L)
                )
            )
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = when {
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED -> w
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED -> h
            else -> min(w, h)
        }
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width, height).toFloat()
        if (side <= 0f) return

        val now = SystemClock.uptimeMillis()
        val timeSec = now / 1000f

        val headerSize = side / 11.4f
        cellSize = (side - headerSize - 8f) / Board.SIZE
        gridLeft = (width - (headerSize + cellSize * Board.SIZE)) / 2f + headerSize
        gridTop = (height - (headerSize + cellSize * Board.SIZE)) / 2f + headerSize

        val gridRight = gridLeft + cellSize * Board.SIZE
        val gridBottom = gridTop + cellSize * Board.SIZE

        bgPaint.shader = LinearGradient(
            gridLeft, gridTop, gridRight, gridBottom,
            Color.parseColor("#CC0A223D"),
            Color.parseColor("#E007182E"),
            Shader.TileMode.CLAMP
        )

        canvas.save()
        if (now < shakeUntilMs) {
            val remain = (shakeUntilMs - now) / 420f
            val dx = (Random.nextFloat() * 2f - 1f) * shakeIntensity * remain
            val dy = (Random.nextFloat() * 2f - 1f) * shakeIntensity * remain
            canvas.translate(dx, dy)
        }

        // Coordinate labels
        labelPaint.textSize = cellSize * 0.46f
        val textOffsetY = (labelPaint.descent() + labelPaint.ascent()) / 2f
        for (i in 0 until Board.SIZE) {
            val cx = gridLeft + i * cellSize + cellSize / 2f
            canvas.drawText(colLabels[i], cx, gridTop - headerSize * 0.40f - textOffsetY, labelPaint)

            val cy = gridTop + i * cellSize + cellSize / 2f
            canvas.drawText((i + 1).toString(), gridLeft - headerSize * 0.50f, cy - textOffsetY, labelPaint)
        }

        // Sea board background
        canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, bgPaint)

        // Subtle animated ocean shimmer lines inside the board
        for (row in 0 until Board.SIZE step 2) {
            val yWave = gridTop + (row + 0.5f) * cellSize + sin((timeSec * 2.1f + row).toDouble()).toFloat() * 3f
            canvas.drawLine(gridLeft + 6f, yWave, gridRight - 6f, yWave, shimmerPaint)
        }

        // Draw continuous detailed ships when showShips is true
        if (showShips) {
            for (ship in board.ships) {
                drawShipHull(canvas, ship.cells, ship.isSunk())
            }
        }

        // Draw cell states (MISS, HIT, SUNK)
        val crossPad = cellSize * 0.24f
        val firePulse = (sin(timeSec * 9.5f) * 0.5f + 0.5f)
        for (y in 0 until Board.SIZE) {
            for (x in 0 until Board.SIZE) {
                val left = gridLeft + x * cellSize
                val top = gridTop + y * cellSize
                val right = left + cellSize
                val bottom = top + cellSize
                val cx = left + cellSize / 2f
                val cy = top + cellSize / 2f

                when (board.grid[y][x]) {
                    CellState.MISS -> {
                        canvas.drawCircle(cx, cy, cellSize * 0.23f, missRingPaint)
                        canvas.drawCircle(cx, cy, cellSize * 0.11f, missDotPaint)
                    }
                    CellState.HIT -> {
                        rect.set(left + 2f, top + 2f, right - 2f, bottom - 2f)
                        canvas.drawRect(rect, hitBgPaint)
                        fireCorePaint.alpha = (120 + firePulse * 115).toInt()
                        canvas.drawCircle(cx, cy, cellSize * (0.18f + firePulse * 0.08f), fireCorePaint)
                        canvas.drawLine(left + crossPad, top + crossPad, right - crossPad, bottom - crossPad, hitCrossPaint)
                        canvas.drawLine(right - crossPad, top + crossPad, left + crossPad, bottom - crossPad, hitCrossPaint)
                    }
                    CellState.SUNK -> {
                        if (!showShips) {
                            val pad = cellSize * 0.08f
                            rect.set(left + pad, top + pad, right - pad, bottom - pad)
                            canvas.drawRoundRect(rect, cellSize * 0.16f, cellSize * 0.16f, sunkHullPaint)
                            canvas.drawRoundRect(rect, cellSize * 0.16f, cellSize * 0.16f, sunkStrokePaint)
                        }
                        canvas.drawLine(left + crossPad, top + crossPad, right - crossPad, bottom - crossPad, hitCrossPaint)
                        canvas.drawLine(right - crossPad, top + crossPad, left + crossPad, bottom - crossPad, hitCrossPaint)
                    }
                    else -> Unit
                }
            }
        }

        // Grid lines
        for (i in 0..Board.SIZE) {
            val xPos = gridLeft + i * cellSize
            val yPos = gridTop + i * cellSize
            canvas.drawLine(xPos, gridTop, xPos, gridBottom, gridPaint)
            canvas.drawLine(gridLeft, yPos, gridRight, yPos, gridPaint)
        }

        // Board outer border (glows green when it's your active firing turn)
        if (highlightActiveTurn) {
            activeBorderPaint.alpha = (165 + (sin(timeSec * 4.5f) * 0.5f + 0.5f) * 90).toInt()
            canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, activeBorderPaint)
        } else {
            canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, borderPaint)
        }

        // Pulsing last shot target frame
        board.lastShot?.let { (lx, ly) ->
            val pad = 2.5f + (sin(timeSec * 6f) * 0.5f + 0.5f) * 2.5f
            val left = gridLeft + lx * cellSize + pad
            val top = gridTop + ly * cellSize + pad
            canvas.drawRect(left, top, left + cellSize - pad * 2f, top + cellSize - pad * 2f, lastShotPaint)
        }

        // Expanding splash / explosion ripples
        val ripIter = ripples.iterator()
        while (ripIter.hasNext()) {
            val r = ripIter.next()
            val progress = (now - r.bornMs).toFloat() / r.lifeMs
            if (progress >= 1f) {
                ripIter.remove()
            } else {
                val cx = gridLeft + r.cellX * cellSize + cellSize / 2f
                val cy = gridTop + r.cellY * cellSize + cellSize / 2f
                fxPaint.style = Paint.Style.STROKE
                fxPaint.strokeWidth = (1f - progress) * 5.5f + 1f
                fxPaint.color = r.color
                fxPaint.alpha = ((1f - progress) * 235).toInt()
                canvas.drawCircle(cx, cy, cellSize * (0.2f + progress * r.maxRadiusScale), fxPaint)
            }
        }

        // Explosion sparks / water droplets
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            val elapsed = now - p.bornMs
            val progress = elapsed.toFloat() / p.lifeMs
            if (progress >= 1f) {
                pIter.remove()
            } else {
                val sec = elapsed / 1000f
                val px = p.x + p.vx * sec
                val py = p.y + p.vy * sec
                fxPaint.style = Paint.Style.FILL
                fxPaint.color = p.color
                fxPaint.alpha = ((1f - progress) * 255).toInt()
                canvas.drawCircle(px, py, p.radius * (1f - progress * 0.5f), fxPaint)
            }
        }

        canvas.restore()

        if (attached && visibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawShipHull(canvas: Canvas, cells: List<Pair<Int, Int>>, sunk: Boolean) {
        if (cells.isEmpty()) return
        val minX = cells.minOf { it.first }
        val maxX = cells.maxOf { it.first }
        val minY = cells.minOf { it.second }
        val maxY = cells.maxOf { it.second }
        val pad = cellSize * 0.12f

        val left = gridLeft + minX * cellSize + pad
        val top = gridTop + minY * cellSize + pad
        val right = gridLeft + (maxX + 1) * cellSize - pad
        val bottom = gridTop + (maxY + 1) * cellSize - pad
        val radius = cellSize * 0.36f

        rect.set(left, top, right, bottom)
        canvas.drawRoundRect(rect, radius, radius, if (sunk) sunkHullPaint else shipHullPaint)
        canvas.drawRoundRect(rect, radius, radius, if (sunk) sunkStrokePaint else shipStrokePaint)

        // Draw naval turret/deck details on intact ships
        if (!sunk) {
            for ((cx, cy) in cells) {
                val centerX = gridLeft + cx * cellSize + cellSize / 2f
                val centerY = gridTop + cy * cellSize + cellSize / 2f
                canvas.drawCircle(centerX, centerY, cellSize * 0.14f, shipDeckPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || cellSize <= 0f) return false
        if (event.action == MotionEvent.ACTION_UP) {
            val x = ((event.x - gridLeft) / cellSize).toInt()
            val y = ((event.y - gridTop) / cellSize).toInt()
            if (x in 0 until Board.SIZE && y in 0 until Board.SIZE) {
                onCellClick?.invoke(x, y)
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
