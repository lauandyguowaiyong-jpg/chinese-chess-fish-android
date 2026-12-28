package com.zfdang.chess.mubu

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.Piece
import com.zfdang.chess.gamelogic.Position
import com.zfdang.chess.gamelogic.Rule
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Self-contained interactive 9x10 Xiangqi board for the M9 Variation Sandbox dialog.
 * Works purely on an isolated cloned Board — never touches the live Game or SurfaceView.
 */
class MubuSandboxView(context: Context) : View(context) {
    var board: Board = Board()
        set(value) {
            field = value
            invalidate()
        }
    var isFlipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var lastMoveFrom: Position? = null
    var lastMoveTo: Position? = null
    var selectedPos: Position? = null
    var onMovePlayed: ((Move) -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F3E2B5") }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5B3F1E"); style = Paint.Style.STROKE }
    private val riverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6A4B25"); textAlign = Paint.Align.CENTER; typeface = Typeface.SERIF }
    private val pieceFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FDF6E4"); style = Paint.Style.FILL }
    private val redStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#A61C1C"); style = Paint.Style.STROKE }
    private val blkStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1F2428"); style = Paint.Style.STROKE }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#660F766E"); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC0F766E"); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arrowHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E60F766E"); style = Paint.Style.FILL }
    private val headPath = Path()

    private var cell = 40f
    private var padX = 24f
    private var padY = 24f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val availH = MeasureSpec.getSize(heightMeasureSpec)
        val idealH = (availW * 10f / 9f).toInt()
        val finalH = when (hMode) {
            MeasureSpec.EXACTLY -> availH
            MeasureSpec.AT_MOST -> minOf(idealH, availH)
            else -> idealH
        }
        val finalW = if (finalH < idealH && finalH > 0) (finalH * 9f / 10f).toInt() else availW
        setMeasuredDimension(finalW, finalH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cell = minOf((w - 28f) / 8f, (h - 28f) / 9f)
        padX = (w - cell * 8f) / 2f
        padY = (h - cell * 9f) / 2f
        linePaint.strokeWidth = (cell * 0.032f).coerceAtLeast(1.4f)
        redStroke.strokeWidth = (cell * 0.055f).coerceAtLeast(2f)
        blkStroke.strokeWidth = (cell * 0.055f).coerceAtLeast(2f)
        riverPaint.textSize = cell * 0.48f
        textPaint.textSize = cell * 0.48f
        arrowPaint.strokeWidth = (cell * 0.11f).coerceAtLeast(4f)
    }

    private fun toScreen(x: Int, y: Int): Pair<Float, Float> {
        val gx = if (isFlipped) 8 - x else x
        val gy = if (isFlipped) 9 - y else y
        return (padX + gx * cell) to (padY + gy * cell)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        for (y in 0..9) {
            val cy = padY + y * cell
            canvas.drawLine(padX, cy, padX + 8 * cell, cy, linePaint)
        }
        for (x in 0..8) {
            val cx = padX + x * cell
            if (x == 0 || x == 8) {
                canvas.drawLine(cx, padY, cx, padY + 9 * cell, linePaint)
            } else {
                canvas.drawLine(cx, padY, cx, padY + 4 * cell, linePaint)
                canvas.drawLine(cx, padY + 5 * cell, cx, padY + 9 * cell, linePaint)
            }
        }
        // Palaces
        canvas.drawLine(padX + 3 * cell, padY, padX + 5 * cell, padY + 2 * cell, linePaint)
        canvas.drawLine(padX + 5 * cell, padY, padX + 3 * cell, padY + 2 * cell, linePaint)
        canvas.drawLine(padX + 3 * cell, padY + 7 * cell, padX + 5 * cell, padY + 9 * cell, linePaint)
        canvas.drawLine(padX + 5 * cell, padY + 7 * cell, padX + 3 * cell, padY + 9 * cell, linePaint)

        val ry = padY + 4.5f * cell + riverPaint.textSize * 0.35f
        canvas.drawText(if (isFlipped) "漢 界" else "楚 河", padX + 2 * cell, ry, riverPaint)
        canvas.drawText(if (isFlipped) "楚 河" else "漢 界", padX + 6 * cell, ry, riverPaint)

        // Highlight last move
        lastMoveTo?.let { pos ->
            val (cx, cy) = toScreen(pos.x, pos.y)
            canvas.drawCircle(cx, cy, cell * 0.46f, selPaint)
        }
        selectedPos?.let { pos ->
            val (cx, cy) = toScreen(pos.x, pos.y)
            canvas.drawCircle(cx, cy, cell * 0.48f, selPaint)
        }

        // Pieces
        val radius = cell * 0.43f
        val fm = textPaint.fontMetrics
        val textOffset = -(fm.ascent + fm.descent) / 2f
        for (x in 0..8) {
            for (y in 0..9) {
                val p = board.getPieceByPosition(x, y)
                if (!Piece.isValid(p)) continue
                val (cx, cy) = toScreen(x, y)
                canvas.drawCircle(cx, cy, radius, pieceFill)
                val red = Piece.isRed(p)
                canvas.drawCircle(cx, cy, radius, if (red) redStroke else blkStroke)
                textPaint.color = if (red) Color.parseColor("#B42318") else Color.parseColor("#1E242B")
                canvas.drawText(pieceLabel(p), cx, cy + textOffset, textPaint)
            }
        }

        // Last move arrow
        val f = lastMoveFrom
        val t = lastMoveTo
        if (f != null && t != null) {
            val (x1, y1) = toScreen(f.x, f.y)
            val (x2, y2) = toScreen(t.x, t.y)
            val dx = x2 - x1; val dy = y2 - y1
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val ux = dx / dist; val uy = dy / dist
            val headLen = cell * 0.34f
            val tipX = x2 - ux * (radius * 0.6f)
            val tipY = y2 - uy * (radius * 0.6f)
            canvas.drawLine(x1 + ux * radius * 0.5f, y1 + uy * radius * 0.5f, tipX - ux * headLen * 0.6f, tipY - uy * headLen * 0.6f, arrowPaint)
            val ang = atan2(dy.toDouble(), dx.toDouble())
            val wing = Math.toRadians(28.0)
            headPath.reset()
            headPath.moveTo(tipX, tipY)
            headPath.lineTo((tipX - headLen * cos(ang - wing)).toFloat(), (tipY - headLen * sin(ang - wing)).toFloat())
            headPath.lineTo((tipX - headLen * cos(ang + wing)).toFloat(), (tipY - headLen * sin(ang + wing)).toFloat())
            headPath.close()
            canvas.drawPath(headPath, arrowHeadPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP) return true
        val gx = Math.round((event.x - padX) / cell)
        val gy = Math.round((event.y - padY) / cell)
        if (gx !in 0..8 || gy !in 0..9) return true
        val bx = if (isFlipped) 8 - gx else gx
        val by = if (isFlipped) 9 - gy else gy
        val pos = Position(bx, by)

        val sel = selectedPos
        if (sel == null) {
            val p = board.getPieceByPosition(pos)
            if (Piece.isValid(p) && Piece.isRed(p) == board.bRedGo) {
                selectedPos = pos
                invalidate()
            }
        } else if (sel == pos) {
            selectedPos = null
            invalidate()
        } else {
            val mv = Move(sel, pos, board)
            if (Rule.isValidMove(mv, board)) {
                selectedPos = null
                onMovePlayed?.invoke(mv)
            } else {
                val p = board.getPieceByPosition(pos)
                selectedPos = if (Piece.isValid(p) && Piece.isRed(p) == board.bRedGo) pos else null
                invalidate()
            }
        }
        return true
    }

    private fun pieceLabel(p: Int): String = when (p) {
        Piece.WSHUAI -> "帥"
        Piece.WSHI -> "仕"
        Piece.WXIANG -> "相"
        Piece.WMA -> "馬"
        Piece.WJU -> "車"
        Piece.WPAO -> "炮"
        Piece.WBING -> "兵"
        Piece.BJIANG -> "將"
        Piece.BSHI -> "士"
        Piece.BXIANG -> "象"
        Piece.BMA -> "马"
        Piece.BJU -> "車"
        Piece.BPAO -> "砲"
        Piece.BZU -> "卒"
        else -> "?"
    }
}
