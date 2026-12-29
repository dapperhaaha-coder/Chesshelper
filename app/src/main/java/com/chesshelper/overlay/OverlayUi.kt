package com.chesshelper.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.chesshelper.overlay.core.AnalysisController

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

/** Window parameters in raw screen coordinates, so arrows line up with the board. */
fun overlayParams(width: Int, height: Int, x: Int, y: Int): WindowManager.LayoutParams =
    WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).also {
        it.gravity = Gravity.TOP or Gravity.LEFT
        it.x = x
        it.y = y
        if (Build.VERSION.SDK_INT >= 28) {
            it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) it.setFitInsetsTypes(0)
    }

@Suppress("DEPRECATION")
fun WindowManager.screenSize(): Point =
    if (Build.VERSION.SDK_INT >= 30) {
        val bounds = currentWindowMetrics.bounds
        Point(bounds.width(), bounds.height())
    } else {
        Point().also { defaultDisplay.getRealSize(it) }
    }

private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

/** Reports drag distances; a press that never moves is a click. */
@SuppressLint("ClickableViewAccessibility")
fun View.onDrag(move: (dx: Int, dy: Int) -> Unit, end: () -> Unit) {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var startX = 0f
    var startY = 0f
    var lastX = 0f
    var lastY = 0f
    var dragging = false
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                lastX = startX
                lastY = startY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && kotlin.math.hypot(event.rawX - startX, event.rawY - startY) > slop) dragging = true
                if (dragging) {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    lastX += dx
                    lastY += dy
                    move(dx, dy)
                }
            }
            MotionEvent.ACTION_UP -> if (dragging) end() else view.performClick()
            MotionEvent.ACTION_CANCEL -> end()
        }
        true
    }
}

fun createBubble(context: Context): TextView = TextView(context).apply {
    text = "♞"
    textSize = 28f
    gravity = Gravity.CENTER
    setTextColor(Color.WHITE)
    background = rounded(Color.argb(220, 46, 125, 50), context.dp(28).toFloat())
    contentDescription = "Open chess analysis"
}

/** The compact analysis panel. All behaviour is supplied by the service. */
class Panel(context: Context, initialDepth: Int) {
    val root = LinearLayout(context)
    val header = TextView(context)
    val resizeHandle = TextView(context)
    val evaluation = TextView(context)
    val status = TextView(context)
    val bestMove = TextView(context)
    val line = TextView(context)
    private val depthLabel = TextView(context)
    private val depthBar = SeekBar(context)

    var onStart: () -> Unit = {}
    var onStop: () -> Unit = {}
    var onClose: () -> Unit = {}
    var onMinimize: () -> Unit = {}
    var onFlip: () -> Unit = {}
    var onAlign: () -> Unit = {}
    var onPaste: () -> Unit = {}
    var onDepth: (Int) -> Unit = {}

    init {
        root.orientation = LinearLayout.VERTICAL
        root.background = rounded(Color.argb(225, 24, 26, 30), context.dp(12).toFloat())
        root.setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(2))

        fun label(view: TextView, size: Float, color: Int = Color.WHITE) = view.apply {
            textSize = size
            setTextColor(color)
        }

        fun button(title: String, action: () -> Unit) = Button(context).apply {
            text = title
            textSize = 12f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            setOnClickListener { action() }
        }

        fun row(vararg buttons: Button) = LinearLayout(context).apply {
            buttons.forEach { addView(it, LinearLayout.LayoutParams(0, context.dp(40), 1f)) }
        }

        val top = LinearLayout(context)
        label(header, 14f).text = "♞ Chess Helper"
        header.gravity = Gravity.CENTER_VERTICAL
        top.addView(header, LinearLayout.LayoutParams(0, context.dp(36), 1f))
        for ((symbol, action) in listOf<Pair<String, () -> Unit>>("—" to { onMinimize() }, "✕" to { onClose() })) {
            val icon = label(TextView(context), 18f)
            icon.text = symbol
            icon.gravity = Gravity.CENTER
            icon.setOnClickListener { action() }
            top.addView(icon, context.dp(36), context.dp(36))
        }
        root.addView(top)

        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body.addView(label(evaluation, 28f).apply { text = "–" })
        body.addView(label(status, 12f, Color.LTGRAY))
        body.addView(label(bestMove, 18f, Color.rgb(90, 220, 110)))
        body.addView(label(line, 13f))
        body.addView(label(depthLabel, 12f, Color.LTGRAY))
        depthBar.max = AnalysisController.MAX_DEPTH - AnalysisController.MIN_DEPTH
        depthBar.progress = initialDepth - AnalysisController.MIN_DEPTH
        depthLabel.text = "Depth limit: $initialDepth"
        depthBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                depthLabel.text = "Depth limit: ${progress + AnalysisController.MIN_DEPTH}"
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {
                onDepth(bar.progress + AnalysisController.MIN_DEPTH)
            }
        })
        body.addView(depthBar, LinearLayout.LayoutParams.MATCH_PARENT, context.dp(32))
        body.addView(row(button("Start") { onStart() }, button("Stop") { onStop() }, button("Close") { onClose() }))
        body.addView(row(button("Flip") { onFlip() }, button("Align") { onAlign() }, button("Paste FEN") { onPaste() }))
        root.addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        label(resizeHandle, 16f, Color.LTGRAY).text = "◢"
        resizeHandle.gravity = Gravity.END
        root.addView(resizeHandle, LinearLayout.LayoutParams(context.dp(40), context.dp(24)).apply {
            gravity = Gravity.END
        })
    }
}
