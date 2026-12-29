package com.chesshelper.overlay

import com.chesshelper.overlay.core.AnalysisController
import com.chesshelper.overlay.core.BoardGeometry
import com.chesshelper.overlay.core.Position
import com.chesshelper.overlay.core.Score
import com.chesshelper.overlay.core.SearchInfo
import com.chesshelper.overlay.core.Uci
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class CoreTest {
    private fun perft(p: Position, depth: Int): Long =
        if (depth == 0) 1 else p.legalMoves().sumOf { perft(p.play(it), depth - 1) }

    private val kiwipete = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"

    @Test fun moveGenerationMatchesPublishedPerftCounts() {
        assertEquals(197281L, perft(Position.fromFen(Position.START_FEN), 4))
        assertEquals(97862L, perft(Position.fromFen(kiwipete), 3))
        assertEquals(43238L, perft(Position.fromFen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1"), 4))
        assertEquals(9467L, perft(Position.fromFen("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1"), 3))
        assertEquals(62379L, perft(Position.fromFen("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8"), 3))
    }

    @Test fun rejectsIllegalFen() {
        for (bad in listOf(
            "", "8/8/8/8/8/8/8/8 w - - 0 1", "4k3/8/8/8/8/8/8/4K2P w - - 0 1",
            "4k3/4R3/8/8/8/8/8/4K3 w - - 0 1", "rnbqkbnr/pppppppp/9/8/8/8/PPPPPPPP/RNBQKBNR w - -",
            "4k3/8/8/8/8/8/8/4K3 x - - 0 1",
        )) assertTrue(bad, runCatching { Position.fromFen(bad) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun dropsImpossibleCastlingRights() {
        assertEquals("4k3/8/8/8/8/8/8/4K3 w - - 0 1", Position.fromFen("4k3/8/8/8/8/8/8/4K3 w KQkq e3 0 1").toFen())
    }

    @Test fun formatsScoresFromWhitesView() {
        assertEquals("+2.5", Score.Cp(250).format(true))
        assertEquals("-1.3", Score.Cp(130).format(false))
        assertEquals("0.0", Score.Cp(-3).format(true))
        assertEquals("-M3", Score.Mate(3).format(false))
    }

    @Test fun parsesInfoLines() {
        val info = Uci.parseInfo("info depth 9 seldepth 12 multipv 1 score cp -31 nodes 5 nps 9 pv e2e4 e7e5")
        assertEquals(SearchInfo(9, Score.Cp(-31), listOf("e2e4", "e7e5")), info)
        assertNull(Uci.parseInfo("info depth 9 score cp 20 lowerbound pv e2e4"))
        assertNull(Uci.parseInfo("info string hello"))
    }

    @Test fun writesSan() {
        val start = Position.fromFen(Position.START_FEN)
        assertEquals("1. e4 e5 2. Nf3", Uci.pvToSan(start, listOf("e2e4", "e7e5", "g1f3")))
        val castle = Position.fromFen(kiwipete)
        assertEquals("O-O", castle.san(castle.findMove("e1g1")!!))
        val knights = Position.fromFen("4k3/8/8/8/8/8/8/1N2KN2 w - - 0 1")
        assertEquals("Nbd2", knights.san(knights.findMove("b1d2")!!))
    }

    @Test fun mapsSquaresForBothSides() {
        assertEquals(50f to 750f, BoardGeometry.centre(0, 800f, false))
        assertEquals(750f to 50f, BoardGeometry.centre(0, 800f, true))
        for (sq in 0..63) for (black in listOf(false, true)) {
            val (x, y) = BoardGeometry.centre(sq, 800f, black)
            assertEquals(sq, BoardGeometry.squareAt(x, y, 800f, black))
        }
    }

    /** Runs only when STOCKFISH_PATH points at a UCI engine binary on this machine. */
    @Test fun controllerDrivesARealEngine() {
        val path = System.getenv("STOCKFISH_PATH")
        assumeTrue(path != null)
        val events = LinkedBlockingQueue<Pair<String, String?>>()
        val controller = AnalysisController(
            { ProcessBuilder(path).redirectErrorStream(true).start() },
            mapOf("Threads" to "1", "Hash" to "16"),
            object : AnalysisController.Listener {
                override fun onSearching(position: Position, depth: Int) {}
                override fun onInfo(position: Position, info: SearchInfo) {
                    events.add("info" to position.toFen())
                }
                override fun onFinished(position: Position, bestMove: String?) {
                    events.add((bestMove ?: "none") to position.toFen())
                }
                override fun onStopped() {
                    events.add("stopped" to null)
                }
                override fun onError(message: String) {
                    events.add("error" to message)
                }
            },
        )
        fun await(want: (Pair<String, String?>) -> Boolean): Pair<String, String?> {
            while (true) {
                val e = events.poll(20, TimeUnit.SECONDS) ?: error("Timed out")
                assertTrue(e.toString(), e.first != "error")
                if (want(e)) return e
            }
        }
        try {
            val mateInOne = Position.fromFen("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1")
            controller.analyze(mateInOne, 8)
            assertEquals("a1a8", await { it.first != "info" }.first)

            // Rapid position changes: only the last one may report a result.
            val start = Position.fromFen(Position.START_FEN)
            controller.analyze(start, 30)
            await { it.first == "info" }
            controller.analyze(Position.fromFen(kiwipete), 30)
            controller.analyze(mateInOne, 6)
            val result = await { it.first != "info" }
            assertEquals("a1a8", result.first)
            assertEquals(mateInOne.toFen(), result.second)

            controller.analyze(start, 30)
            await { it.first == "info" }
            controller.stop()
            await { it.first == "stopped" }
            controller.analyze(start, 5)
            assertEquals(start.toFen(), await { it.first != "info" }.second)
        } finally {
            controller.shutdown()
        }
    }
}
