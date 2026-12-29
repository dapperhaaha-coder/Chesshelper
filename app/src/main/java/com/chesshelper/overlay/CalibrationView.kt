package com.chesshelper.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Grid the user drags and resizes until it matches the board underneath. */
@SuppressLint("ViewConstructor")
class CalibrationView(
    context: Context,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onResize: (delta: Int) -> Unit,
    private val onDone: () -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var resizing = false
    private val handle get() = width / 6f

    override fun onDraw(canvas: Canvas) {
        val s = width / 8f
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(45, 0, 160, 255)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.rgb(0, 160, 255)
        paint.strokeWidth = 3f
        for (i in 0..8) {
            val p = (i * s).coerceIn(1.5f, width - 1.5f)
            canvas.drawLine(p, 0f, p, height.toFloat(), paint)
            canvas.drawLine(0f, p, width.toFloat(), p, paint)
        }
        paint.color = Color.argb(220, 0, 90, 160)
        canvas.drawRect(width - handle, height - handle, width.toFloat(), height.toFloat(), paint)
        canvas.drawRect(width * 0.3f, height * 0.43f, width * 0.7f, height * 0.57f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = s * 0.55f
        canvas.drawText("✓ Done", width / 2f, height / 2f + s * 0.2f, paint)
        canvas.drawText("⤡", width - handle / 2, height - handle / 2 + s * 0.2f, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = downX
                lastY = downY
                resizing = event.x > width - handle && event.y > height - handle
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastX).toInt()
                val dy = (event.rawY - lastY).toInt()
                if (dx != 0 || dy != 0) {
                    if (resizing) onResize(if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) dx else dy)
                    else onMove(dx, dy)
                    lastX += dx
                    lastY += dy
                }
            }
            MotionEvent.ACTION_UP -> {
                val tap = kotlin.math.hypot(event.rawX - downX, event.rawY - downY) < 20
                val onButton = event.x in width * 0.3f..width * 0.7f && event.y in height * 0.43f..height * 0.57f
                if (tap && onButton) onDone()
            }
        }
        return true
    }
}
