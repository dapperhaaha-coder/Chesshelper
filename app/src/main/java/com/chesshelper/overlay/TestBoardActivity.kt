package com.chesshelper.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.chesshelper.overlay.core.BoardGeometry
import com.chesshelper.overlay.core.Position

/** A small playable board that feeds the helper exactly as your own game would. */
class TestBoardActivity : Activity() {
    private val history = mutableListOf(Position.fromFen(Position.START_FEN))
    private var blackAtBottom = false
    private lateinit var board: BoardView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        board = BoardView(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        column.addView(board)
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun button(title: String, action: () -> Unit) {
            buttons.addView(Button(this).apply {
                text = title
                setOnClickListener {
                    action()
                    board.selected = null
                    board.invalidate()
                    publish()
                }
            })
        }
        button("Undo") { if (history.size > 1) history.removeAt(history.lastIndex) }
        button("Reset") { while (history.size > 1) history.removeAt(history.lastIndex) }
        button("Flip") { blackAtBottom = !blackAtBottom }
        button("Send") {}
        column.addView(buttons)
        setContentView(column)
        board.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> board.post { publish() } }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) publish()
    }

    private fun publish() {
        if (board.width == 0) return
        val origin = IntArray(2)
        board.getLocationOnScreen(origin)
        sendBroadcast(
            Intent(FenContract.ACTION).setPackage(packageName)
                .putExtra(FenContract.EXTRA_FEN, history.last().toFen())
                .putExtra(FenContract.EXTRA_ORIENTATION, if (blackAtBottom) "black" else "white")
                .putExtra(FenContract.EXTRA_BOARD_LEFT, origin[0])
                .putExtra(FenContract.EXTRA_BOARD_TOP, origin[1])
                .putExtra(FenContract.EXTRA_BOARD_SIZE, board.width)
        )
    }

    private inner class BoardView(context: Context) : View(context) {
        var selected: Int? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glyphs = mapOf('k' to "♚", 'q' to "♛", 'r' to "♜", 'b' to "♝", 'n' to "♞", 'p' to "♟")

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val side = minOf(MeasureSpec.getSize(widthSpec), (resources.displayMetrics.heightPixels * 0.7f).toInt())
            setMeasuredDimension(side, side)
        }

        override fun onDraw(canvas: Canvas) {
            val s = width / 8f
            val position = history.last()
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = s * 0.8f
            for (sq in 0..63) {
                val (x, y) = BoardGeometry.centre(sq, width.toFloat(), blackAtBottom)
                paint.color = when {
                    sq == selected -> Color.rgb(246, 246, 105)
                    (sq % 8 + sq / 8) % 2 == 0 -> Color.rgb(118, 150, 86)
                    else -> Color.rgb(238, 238, 210)
                }
                canvas.drawRect(x - s / 2, y - s / 2, x + s / 2, y + s / 2, paint)
                val piece = position.pieceAt(sq)
                val glyph = glyphs[piece.lowercaseChar()] ?: continue
                paint.color = if (piece.isUpperCase()) Color.WHITE else Color.BLACK
                paint.setShadowLayer(3f, 0f, 0f, if (piece.isUpperCase()) Color.BLACK else Color.WHITE)
                canvas.drawText(glyph + "\uFE0E", x, y + s * 0.28f, paint)
                paint.clearShadowLayer()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_UP) return true
            val sq = BoardGeometry.squareAt(event.x, event.y, width.toFloat(), blackAtBottom) ?: return true
            val position = history.last()
            val from = selected
            // Promotions default to a queen (listed first by the move generator).
            val move = position.legalMoves().firstOrNull { it.from == from && it.to == sq }
            if (move != null) {
                history.add(position.play(move))
                selected = null
                publish()
            } else {
                selected = sq
            }
            invalidate()
            return true
        }
    }
}
