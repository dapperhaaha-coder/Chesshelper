package com.chesshelper.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.chesshelper.overlay.core.AnalysisController
import com.chesshelper.overlay.core.Position
import com.chesshelper.overlay.core.SearchInfo
import com.chesshelper.overlay.core.Uci
import kotlin.concurrent.thread

/** Foreground service that owns the overlay windows and the engine. */
class OverlayService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var windows: WindowManager
    private lateinit var prefs: Prefs

    private var bubble: View? = null
    private var panel: Panel? = null
    private var arrows: ArrowView? = null
    private var calibration: CalibrationView? = null

    private var controller: AnalysisController? = null
    private var position: Position? = null
    private var analysisOn = true
    private var screenOn = true
    private var destroyed = false
    private var pvMoves: List<String> = emptyList()

    private var boardX = 0
    private var boardY = 0
    private var boardSize = 0

    private val analyzeLater = Runnable { analyzeNow() }

    private val fenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = handleGameIntent(intent)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            if (screenOn) analyzeNow() else controller?.stop()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(1, notification())
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Display over other apps\" first", Toast.LENGTH_LONG).show()
            stopSelf()
            return
        }
        windows = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        loadBoardRect()
        showArrowWindow()
        showBubble()
        register(fenReceiver, IntentFilter(FenContract.ACTION), exported = true)
        register(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }, exported = false)
        setPosition(prefs.lastFen ?: Position.START_FEN)
        startController()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) {
            stopSelf()
        } else if (arrows != null) {
            intent?.let { handleGameIntent(it) }
        }
        return START_NOT_STICKY
    }

    private fun register(receiver: BroadcastReceiver, filter: IntentFilter, exported: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }

    // ---- Engine ----

    private fun startController() {
        panel?.status?.text = "Preparing engine…"
        thread(name = "engine-setup") {
            val result = runCatching {
                val network = EngineFiles.network(applicationContext)
                val binary = EngineFiles.binary(applicationContext)
                AnalysisController(
                    { ProcessBuilder(binary.absolutePath).redirectErrorStream(true).directory(filesDir).start() },
                    EngineFiles.options(network),
                    engineListener,
                )
            }
            main.post {
                result.onSuccess {
                    if (destroyed) it.shutdown() else {
                        controller = it
                        analyzeNow()
                    }
                }.onFailure { showError("Engine setup failed: ${it.message}") }
            }
        }
    }

    private val engineListener = object : AnalysisController.Listener {
        override fun onSearching(position: Position, depth: Int) = onCurrent(position) {
            panel?.status?.text = "Analysing… 0/$depth"
        }

        override fun onInfo(position: Position, info: SearchInfo) = onCurrent(position) {
            pvMoves = info.pv
            latestEval = info.score.format(position.whiteToMove)
            latestLine = Uci.pvToSan(position, info.pv)
            latestBest = info.pv.firstOrNull()?.let { uci ->
                position.findMove(uci)?.let { "Best: ${position.san(it)}  ($uci)" }
            } ?: ""
            latestStatus = "Depth ${info.depth}/${prefs.depth} · " + if (position.whiteToMove) "White to move" else "Black to move"
            render()
        }

        override fun onFinished(position: Position, bestMove: String?) = onCurrent(position) {
            if (bestMove != null && pvMoves.firstOrNull() != bestMove) {
                pvMoves = listOf(bestMove)
                latestBest = position.findMove(bestMove)?.let { "Best: ${position.san(it)}  ($bestMove)" } ?: bestMove
            }
            latestStatus = "$latestStatus · done"
            render()
        }

        override fun onStopped() = Unit

        override fun onError(message: String) {
            main.post { if (!destroyed) showError(message) }
        }
    }

    /** Runs on the main thread, and only if the result still belongs to the position on screen. */
    private fun onCurrent(analysed: Position, block: () -> Unit) {
        main.post {
            if (!destroyed && analysisOn && analysed === position) block()
        }
    }

    private var latestEval = "–"
    private var latestStatus = ""
    private var latestBest = ""
    private var latestLine = ""

    private fun render() {
        panel?.let {
            it.evaluation.text = latestEval
            it.status.text = latestStatus
            it.bestMove.text =
                if (isMyTurn() || latestBest.isEmpty()) latestBest else "Opponent to move, no arrow"
            it.line.text = latestLine
        }
        showArrows()
    }

    /** "My" side is the one at the bottom of the board; Flip changes it. */
    private fun isMyTurn(): Boolean = position?.let { it.whiteToMove != prefs.blackAtBottom } ?: false

    /** Only my own best move is drawn, never the opponent's. */
    private fun showArrows() {
        arrows?.show(if (isMyTurn()) pvMoves.take(1) else emptyList(), prefs.blackAtBottom)
    }

    private fun clearResults(status: String) {
        pvMoves = emptyList()
        latestEval = "–"
        latestStatus = status
        latestBest = ""
        latestLine = ""
        render()
    }

    private fun showError(message: String) {
        clearResults(message)
        if (panel == null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun setPosition(fen: String) {
        val next = try {
            Position.fromFen(fen)
        } catch (e: IllegalArgumentException) {
            position = null
            main.removeCallbacks(analyzeLater)
            controller?.stop()
            showError("Invalid FEN: ${e.message}")
            return
        }
        if (next.toFen() == position?.toFen()) return
        position = next
        prefs.lastFen = next.toFen()
        clearResults("New position") // never leave arrows from the old position on screen
        main.removeCallbacks(analyzeLater)
        main.postDelayed(analyzeLater, 150) // coalesce bursts of updates
    }

    private fun analyzeNow() {
        val current = position ?: return
        if (!analysisOn || !screenOn) return
        if (current.legalMoves().isEmpty()) {
            controller?.stop()
            clearResults(if (current.inCheck()) "Checkmate" else "Stalemate")
            return
        }
        controller?.analyze(current, prefs.depth)
    }

    private fun handleGameIntent(intent: Intent) {
        when (intent.getStringExtra(FenContract.EXTRA_ORIENTATION)) {
            "white" -> prefs.blackAtBottom = false
            "black" -> prefs.blackAtBottom = true
        }
        val size = intent.getIntExtra(FenContract.EXTRA_BOARD_SIZE, 0)
        if (size >= dp(120) && calibration == null) {
            boardX = intent.getIntExtra(FenContract.EXTRA_BOARD_LEFT, boardX)
            boardY = intent.getIntExtra(FenContract.EXTRA_BOARD_TOP, boardY)
            boardSize = size
            saveBoardRect()
            updateArrowWindow()
        }
        intent.getStringExtra(FenContract.EXTRA_FEN)?.let { setPosition(it) }
        showArrows()
    }

    // ---- Board window ----

    private fun rectKey(): String {
        val screen = windows.screenSize()
        return if (screen.x < screen.y) "board_portrait" else "board_landscape"
    }

    private fun loadBoardRect() {
        val screen = windows.screenSize()
        val saved = prefs.getInts(rectKey())
        if (saved != null && saved.size == 3) {
            boardX = saved[0]
            boardY = saved[1]
            boardSize = saved[2]
        } else {
            boardSize = minOf(screen.x, screen.y)
            boardX = (screen.x - boardSize) / 2
            boardY = (screen.y - boardSize) / 2
        }
    }

    private fun saveBoardRect() = prefs.putInts(rectKey(), boardX, boardY, boardSize)

    private fun arrowParams() = overlayParams(boardSize, boardSize, boardX, boardY).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        // Android 12+ blocks touches to the game through a more opaque overlay.
        if (Build.VERSION.SDK_INT >= 31) {
            alpha = getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
        }
    }

    private fun showArrowWindow() {
        arrows = ArrowView(this).also { windows.addView(it, arrowParams()) }
    }

    private fun updateArrowWindow() {
        arrows?.let { windows.updateViewLayout(it, arrowParams()) }
    }

    private fun startCalibration() {
        if (calibration != null) return
        minimize()
        val params = overlayParams(boardSize, boardSize, boardX, boardY)
        val view = CalibrationView(
            this,
            onMove = { dx, dy ->
                boardX += dx
                boardY += dy
                params.x = boardX
                params.y = boardY
                calibration?.let { windows.updateViewLayout(it, params) }
            },
            onResize = { delta ->
                val screen = windows.screenSize()
                boardSize = (boardSize + delta).coerceIn(dp(160), maxOf(screen.x, screen.y))
                params.width = boardSize
                params.height = boardSize
                calibration?.let { windows.updateViewLayout(it, params) }
            },
            onDone = {
                calibration?.let { windows.removeView(it) }
                calibration = null
                saveBoardRect()
                updateArrowWindow()
                showPanel()
            },
        )
        calibration = view
        windows.addView(view, params)
    }

    // ---- Bubble and panel ----

    private fun showBubble() {
        val screen = windows.screenSize()
        val saved = prefs.getInts("bubble")
        val size = dp(56)
        val params = overlayParams(
            size, size,
            (saved?.getOrNull(0) ?: (screen.x - size)).coerceIn(0, screen.x - size),
            (saved?.getOrNull(1) ?: dp(120)).coerceIn(0, screen.y - size),
        )
        val view = createBubble(this)
        view.setOnClickListener {
            windows.removeView(view)
            bubble = null
            showPanel()
        }
        view.onDrag(
            move = { dx, dy ->
                params.x = (params.x + dx).coerceIn(0, windows.screenSize().x - size)
                params.y = (params.y + dy).coerceIn(0, windows.screenSize().y - size)
                windows.updateViewLayout(view, params)
            },
            end = { prefs.putInts("bubble", params.x, params.y) },
        )
        bubble = view
        windows.addView(view, params)
    }

    private fun showPanel() {
        if (panel != null) return
        bubble?.let { windows.removeView(it) }
        bubble = null
        val screen = windows.screenSize()
        val saved = prefs.getInts("panel")?.takeIf { it.size == 4 }
        val width = (saved?.get(2) ?: dp(260)).coerceIn(minOf(dp(200), screen.x), screen.x)
        val height = (saved?.get(3) ?: dp(330)).coerceIn(minOf(dp(180), screen.y), screen.y)
        val params = overlayParams(
            width, height,
            (saved?.get(0) ?: dp(8)).coerceIn(0, screen.x - width),
            (saved?.get(1) ?: dp(48)).coerceIn(0, screen.y - height),
        )
        val next = Panel(this, prefs.depth)
        val save = { prefs.putInts("panel", params.x, params.y, params.width, params.height) }
        next.header.onDrag(
            move = { dx, dy ->
                val bounds = windows.screenSize()
                params.x = (params.x + dx).coerceIn(0, maxOf(0, bounds.x - params.width))
                params.y = (params.y + dy).coerceIn(0, maxOf(0, bounds.y - params.height))
                windows.updateViewLayout(next.root, params)
            },
            end = save,
        )
        next.resizeHandle.onDrag(
            move = { dx, dy ->
                val bounds = windows.screenSize()
                params.width = (params.width + dx).coerceIn(minOf(dp(200), bounds.x), bounds.x)
                params.height = (params.height + dy).coerceIn(minOf(dp(180), bounds.y), bounds.y)
                windows.updateViewLayout(next.root, params)
            },
            end = save,
        )
        next.onStart = {
            analysisOn = true
            if (position != null) clearResults("Starting…")
            analyzeNow()
        }
        next.onStop = {
            analysisOn = false
            main.removeCallbacks(analyzeLater)
            controller?.stop()
            clearResults("Stopped")
        }
        next.onClose = { stopSelf() }
        next.onMinimize = { minimize() }
        next.onFlip = {
            prefs.blackAtBottom = !prefs.blackAtBottom
            render()
            Toast.makeText(this, if (prefs.blackAtBottom) "You play Black" else "You play White", Toast.LENGTH_SHORT).show()
        }
        next.onAlign = { startCalibration() }
        next.onPaste = { paste(next, params) }
        next.onDepth = {
            prefs.depth = it
            analyzeNow()
        }
        panel = next
        windows.addView(next.root, params)
        render()
    }

    private fun minimize() {
        val current = panel ?: return
        windows.removeView(current.root)
        panel = null
        showBubble()
    }

    /** Android only lets the focused window read the clipboard, so take focus briefly. */
    private fun paste(target: Panel, params: WindowManager.LayoutParams) {
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        windows.updateViewLayout(target.root, params)
        main.postDelayed({
            if (panel !== target) return@postDelayed
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            windows.updateViewLayout(target.root, params)
            if (text.isNullOrBlank()) showError("Clipboard is empty") else setPosition(text.trim())
        }, 300)
    }

    // ---- Lifecycle ----

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (arrows == null) return
        calibration?.let { windows.removeView(it) }
        calibration = null
        loadBoardRect()
        updateArrowWindow()
        if (panel != null) {
            minimize()
            showPanel()
        } else {
            bubble?.let { windows.removeView(it) }
            showBubble()
        }
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacksAndMessages(null)
        if (arrows != null) {
            unregisterReceiver(fenReceiver)
            unregisterReceiver(screenReceiver)
        }
        listOfNotNull(arrows, calibration, panel?.root, bubble).forEach { windows.removeView(it) }
        arrows = null
        controller?.shutdown()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("overlay", "Floating helper", NotificationManager.IMPORTANCE_LOW)
        )
        val close = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, "overlay")
            .setSmallIcon(R.drawable.ic_knight)
            .setContentTitle("Chess Helper is running")
            .addAction(Notification.Action.Builder(null, "Close", close).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_CLOSE = "com.chesshelper.overlay.action.CLOSE"
    }
}
