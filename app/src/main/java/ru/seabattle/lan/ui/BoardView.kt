package ru.seabattle.lan.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import ru.seabattle.lan.model.Board
import ru.seabattle.lan.model.CellState
import kotlin.math.min

class BoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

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

    var interactive: Boolean = true
    var onCellClick: ((Int, Int) -> Unit)? = null

    private val colLabels = arrayOf("А", "Б", "В", "Г", "Д", "Е", "Ж", "З", "И", "К")

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F1D33")
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#274060")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textAlign = Paint.Align.CENTER
    }
    private val shipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0284C7")
        style = Paint.Style.FILL
    }
    private val shipStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7DD3FC")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val hitBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7C2D12")
        style = Paint.Style.FILL
    }
    private val sunkBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7F1D1D")
        style = Paint.Style.FILL
    }
    private val hitCrossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val missPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        style = Paint.Style.FILL
    }
    private val lastShotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FACC15")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private var gridLeft = 0f
    private var gridTop = 0f
    private var cellSize = 0f
    private val rect = RectF()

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

        val headerSize = side / 11.4f
        cellSize = (side - headerSize - 6f) / Board.SIZE
        gridLeft = (width - (headerSize + cellSize * Board.SIZE)) / 2f + headerSize
        gridTop = (height - (headerSize + cellSize * Board.SIZE)) / 2f + headerSize

        labelPaint.textSize = cellSize * 0.48f
        val textOffsetY = (labelPaint.descent() + labelPaint.ascent()) / 2f

        // Draw coordinate headers
        for (i in 0 until Board.SIZE) {
            val cx = gridLeft + i * cellSize + cellSize / 2f
            canvas.drawText(colLabels[i], cx, gridTop - headerSize * 0.42f - textOffsetY, labelPaint)

            val cy = gridTop + i * cellSize + cellSize / 2f
            canvas.drawText((i + 1).toString(), gridLeft - headerSize * 0.5f, cy - textOffsetY, labelPaint)
        }

        // Board background
        val gridRight = gridLeft + cellSize * Board.SIZE
        val gridBottom = gridTop + cellSize * Board.SIZE
        canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, bgPaint)

        // Draw cells
        val pad = cellSize * 0.12f
        val crossPad = cellSize * 0.24f
        for (y in 0 until Board.SIZE) {
            for (x in 0 until Board.SIZE) {
                val left = gridLeft + x * cellSize
                val top = gridTop + y * cellSize
                val right = left + cellSize
                val bottom = top + cellSize
                when (board.grid[y][x]) {
                    CellState.SHIP -> {
                        if (showShips) {
                            rect.set(left + pad, top + pad, right - pad, bottom - pad)
                            canvas.drawRoundRect(rect, cellSize * 0.16f, cellSize * 0.16f, shipPaint)
                            canvas.drawRoundRect(rect, cellSize * 0.16f, cellSize * 0.16f, shipStrokePaint)
                        }
                    }
                    CellState.MISS -> {
                        canvas.drawCircle(
                            left + cellSize / 2f,
                            top + cellSize / 2f,
                            cellSize * 0.16f,
                            missPaint
                        )
                    }
                    CellState.HIT -> {
                        rect.set(left + 2f, top + 2f, right - 2f, bottom - 2f)
                        canvas.drawRect(rect, hitBgPaint)
                        canvas.drawLine(left + crossPad, top + crossPad, right - crossPad, bottom - crossPad, hitCrossPaint)
                        canvas.drawLine(right - crossPad, top + crossPad, left + crossPad, bottom - crossPad, hitCrossPaint)
                    }
                    CellState.SUNK -> {
                        rect.set(left + 2f, top + 2f, right - 2f, bottom - 2f)
                        canvas.drawRect(rect, sunkBgPaint)
                        canvas.drawLine(left + crossPad, top + crossPad, right - crossPad, bottom - crossPad, hitCrossPaint)
                        canvas.drawLine(right - crossPad, top + crossPad, left + crossPad, bottom - crossPad, hitCrossPaint)
                    }
                    CellState.EMPTY -> Unit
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

        // Outer border
        canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, borderPaint)

        // Highlight last shot
        board.lastShot?.let { (lx, ly) ->
            val left = gridLeft + lx * cellSize + 3f
            val top = gridTop + ly * cellSize + 3f
            canvas.drawRect(left, top, left + cellSize - 6f, top + cellSize - 6f, lastShotPaint)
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
