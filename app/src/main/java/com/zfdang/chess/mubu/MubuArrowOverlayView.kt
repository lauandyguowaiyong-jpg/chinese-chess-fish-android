package com.zfdang.chess.mubu

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Transparent non-blocking arrow overlay aligned pixel-for-pixel with ChessView.java.
 * M8: honors isFlipped so arrows align accurately when the player chooses Black.
 */
class MubuArrowOverlayView(context: Context) : View(context) {
    companion object {
        private const val BOARD_WIDTH = 1240f
        private const val BOARD_PIECE_HALF = 55f
        private const val BOARD_X_OFFSET = 22f
        private const val BOARD_Y_OFFSET = 5f
        private const val BOARD_GRID_INTERVAL = 136f
    }

    private var bestUci: String? = null
    private var bookUci: String? = null
    var isFlipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var showArrows: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val bestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC0F766E")
        style = Paint.Style.STROKE
        strokeWidth = 14f
        strokeCap = Paint.Cap.ROUND
    }
    private val bestHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60F766E")
        style = Paint.Style.FILL
    }
    private val bookPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3475569")
        style = Paint.Style.STROKE
        strokeWidth = 10f
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
    }
    private val bookHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC475569")
        style = Paint.Style.FILL
    }
    private val headPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setMoves(best: String?, book: String?) {
        bestUci = best?.takeIf { it.length >= 4 }
        bookUci = book?.takeIf { it.length >= 4 }
        invalidate()
    }

    fun clear() {
        bestUci = null
        bookUci = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showArrows || width <= 0 || height <= 0) return
        val scale = width / BOARD_WIDTH
        bestPaint.strokeWidth = 16f * scale
        bookPaint.strokeWidth = 11f * scale
        bookPaint.pathEffect = DashPathEffect(floatArrayOf(20f * scale, 14f * scale), 0f)

        val bk = bookUci
        val bt = bestUci
        if (bk != null && bk != bt) {
            drawUciArrow(canvas, bk, scale, bookPaint, bookHeadPaint, 26f * scale)
        }
        if (bt != null) {
            drawUciArrow(canvas, bt, scale, bestPaint, bestHeadPaint, 34f * scale)
        }
    }

    private fun uciToCenter(sq: String, scale: Float): Pair<Float, Float>? {
        val file = sq[0] - 'a'
        val rank = sq[1] - '0'
        if (file !in 0..8 || rank !in 0..9) return null
        val boardY = 9 - rank
        val gx = if (isFlipped) 8 - file else file
        val gy = if (isFlipped) 9 - boardY else boardY
        val cx = (gx * BOARD_GRID_INTERVAL + BOARD_X_OFFSET + BOARD_PIECE_HALF) * scale
        val cy = (gy * BOARD_GRID_INTERVAL + BOARD_Y_OFFSET + BOARD_PIECE_HALF) * scale
        return cx to cy
    }

    private fun drawUciArrow(
        canvas: Canvas,
        uci: String,
        scale: Float,
        linePaint: Paint,
        headPaint: Paint,
        headLen: Float,
    ) {
        val start = uciToCenter(uci.substring(0, 2), scale) ?: return
        val end = uciToCenter(uci.substring(2, 4), scale) ?: return
        val dx = end.first - start.first
        val dy = end.second - start.second
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        val ux = dx / dist
        val uy = dy / dist
        val sx = start.first + ux * 22f * scale
        val sy = start.second + uy * 22f * scale
        val tipX = end.first - ux * 20f * scale
        val tipY = end.second - uy * 20f * scale
        val lineEndX = tipX - ux * (headLen * 0.7f)
        val lineEndY = tipY - uy * (headLen * 0.7f)

        canvas.drawLine(sx, sy, lineEndX, lineEndY, linePaint)

        val angle = atan2(dy.toDouble(), dx.toDouble())
        val wing = Math.toRadians(28.0)
        headPath.reset()
        headPath.moveTo(tipX, tipY)
        headPath.lineTo(
            (tipX - headLen * cos(angle - wing)).toFloat(),
            (tipY - headLen * sin(angle - wing)).toFloat(),
        )
        headPath.lineTo(
            (tipX - headLen * cos(angle + wing)).toFloat(),
            (tipY - headLen * sin(angle + wing)).toFloat(),
        )
        headPath.close()
        canvas.drawPath(headPath, headPaint)
    }
}
