package com.chesshelper.overlay.core

import java.io.BufferedWriter
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Owns one long-lived UCI engine process. All state lives on a single thread, and a new
 * search is only started after the previous one has answered "bestmove", so results can
 * never be attributed to the wrong position. Listener calls arrive on that thread.
 */
class AnalysisController(
    private val launch: () -> Process,
    private val options: Map<String, String>,
    private val listener: Listener,
) {
    interface Listener {
        fun onSearching(position: Position, depth: Int)
        fun onInfo(position: Position, info: SearchInfo)
        fun onFinished(position: Position, bestMove: String?)
        fun onStopped()
        fun onError(message: String)
    }

    private data class Request(val position: Position, val depth: Int)

    private enum class State { OFF, STARTING, IDLE, SEARCHING, STOPPING }

    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var state = State.OFF
    private var process: Process? = null
    private var input: BufferedWriter? = null
    private var pending: Request? = null
    private var current: Request? = null
    private var startupTimeout: ScheduledFuture<*>? = null
    private var lastEngineMessage = ""

    fun analyze(position: Position, depth: Int) = post {
        pending = Request(position, depth.coerceIn(MIN_DEPTH, MAX_DEPTH))
        when (state) {
            State.OFF -> startEngine()
            State.IDLE -> startPending()
            State.SEARCHING -> {
                state = State.STOPPING
                send("stop")
            }
            State.STARTING, State.STOPPING -> Unit
        }
    }

    fun stop() = post {
        pending = null
        if (state == State.SEARCHING) {
            state = State.STOPPING
            send("stop")
        }
        listener.onStopped()
    }

    /** Quits the engine and releases the thread. The controller cannot be reused. */
    fun shutdown() {
        post {
            pending = null
            val engine = process
            send("stop")
            send("quit")
            killEngine(waitMillis = if (engine == null) 0 else 500)
        }
        executor.shutdown()
    }

    private fun post(block: () -> Unit) {
        try {
            executor.execute {
                try {
                    block()
                } catch (e: Exception) {
                    fail("Engine error: ${e.message}")
                }
            }
        } catch (_: RejectedExecutionException) {
            // Already shut down.
        }
    }

    private fun startEngine() {
        state = State.STARTING
        lastEngineMessage = ""
        val engine = launch()
        process = engine
        input = engine.outputStream.bufferedWriter()
        thread(name = "uci-reader", isDaemon = true) {
            try {
                engine.inputStream.bufferedReader().forEachLine { line -> post { onLine(engine, line) } }
            } catch (_: Exception) {
                // Stream closed: handled as process exit below.
            }
            post {
                if (engine === process) {
                    fail("The engine stopped unexpectedly. $lastEngineMessage".trim())
                }
            }
        }
        startupTimeout = executor.schedule(
            { if (state == State.STARTING) fail("The engine did not start in time. $lastEngineMessage".trim()) },
            30, TimeUnit.SECONDS,
        )
        send("uci")
    }

    private fun onLine(source: Process, line: String) {
        if (source !== process) return
        // Keep the first error: later lines only say that the engine is shutting down.
        if (line.startsWith("info string") && !lastEngineMessage.startsWith("ERROR")) {
            lastEngineMessage = line.removePrefix("info string").trim()
        }
        when {
            line == "uciok" -> {
                options.forEach { (name, value) -> send("setoption name $name value $value") }
                send("isready")
            }
            line == "readyok" && state == State.STARTING -> {
                startupTimeout?.cancel(false)
                state = State.IDLE
                startPending()
            }
            line.startsWith("bestmove") -> {
                val finished = current
                val wasSearching = state == State.SEARCHING
                state = State.IDLE
                current = null
                if (wasSearching && finished != null) {
                    val move = line.split(' ').getOrNull(1)?.takeIf { it != "(none)" }
                    listener.onFinished(finished.position, move)
                }
                startPending()
            }
            state == State.SEARCHING -> {
                val request = current ?: return
                Uci.parseInfo(line)?.let { listener.onInfo(request.position, it) }
            }
        }
    }

    private fun startPending() {
        val request = pending ?: return
        pending = null
        current = request
        state = State.SEARCHING
        send("position fen ${request.position.toFen()}")
        send("go depth ${request.depth}")
        listener.onSearching(request.position, request.depth)
    }

    private fun send(command: String) {
        val out = input ?: return
        try {
            out.write(command)
            out.write("\n")
            out.flush()
        } catch (_: Exception) {
            // A dead engine is reported by the reader thread.
        }
    }

    private fun fail(message: String) {
        pending = null
        killEngine(waitMillis = 0)
        listener.onError(message)
    }

    private fun killEngine(waitMillis: Long) {
        startupTimeout?.cancel(false)
        val engine = process
        process = null
        input = null
        current = null
        state = State.OFF
        if (engine != null) {
            if (waitMillis == 0L || !engine.waitFor(waitMillis, TimeUnit.MILLISECONDS)) engine.destroy()
        }
    }

    companion object {
        const val MIN_DEPTH = 1
        const val MAX_DEPTH = 30
    }
}
