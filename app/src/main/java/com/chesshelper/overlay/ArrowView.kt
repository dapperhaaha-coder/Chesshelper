package com.chesshelper.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.chesshelper.overlay.core.BoardGeometry
import com.chesshelper.overlay.core.parseSquare
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Transparent view covering exactly the board: best move in green, expected reply in orange. */
class ArrowView(context: Context) : View(context) {
    private var moves: List<String> = emptyList()
    private var blackAtBottom = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun show(moves: List<String>, blackAtBottom: Boolean) {
        this.moves = moves.take(2)
        this.blackAtBottom = blackAtBottom
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Reply first, so the best move is drawn on top.
        for (i in moves.indices.reversed()) {
            val from = parseSquare(moves[i].take(2)) ?: continue
            val to = parseSquare(moves[i].drop(2).take(2)) ?: continue
            val color = if (i == 0) Color.argb(235, 30, 200, 70) else Color.argb(130, 255, 150, 0)
            draw(canvas, from, to, color, if (i == 0) 1f else 0.65f)
        }
    }

    private fun draw(canvas: Canvas, from: Int, to: Int, color: Int, scale: Float) {
        val size = minOf(width, height).toFloat()
        val (x1, y1) = BoardGeometry.centre(from, size, blackAtBottom)
        val (x2, y2) = BoardGeometry.centre(to, size, blackAtBottom)
        val square = size / 8
        val angle = atan2(y2 - y1, x2 - x1)
        val head = square * 0.45f * scale
        val baseX = x2 - head * cos(angle)
        val baseY = y2 - head * sin(angle)
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = square * 0.18f * scale
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(x1, y1, baseX, baseY, paint)
        paint.style = Paint.Style.FILL
        val wing = head * 0.65f
        val path = Path().apply {
            moveTo(x2, y2)
            lineTo(baseX - wing * sin(angle), baseY + wing * cos(angle))
            lineTo(baseX + wing * sin(angle), baseY - wing * cos(angle))
            close()
        }
        canvas.drawPath(path, paint)
    }
}
