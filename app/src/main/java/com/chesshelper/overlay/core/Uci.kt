package com.chesshelper.overlay.core

import java.util.Locale

/** Engine score, from the point of view of the side to move (as sent by UCI). */
sealed class Score {
    data class Cp(val value: Int) : Score()
    data class Mate(val moves: Int) : Score()

    /** Display text from White's point of view: +2.5, -1.3, +M3, -M2. */
    fun format(whiteToMove: Boolean): String {
        val sign = if (whiteToMove) 1 else -1
        return when (this) {
            is Cp -> {
                val pawns = sign * value / 100.0
                val text = String.format(Locale.US, "%.1f", kotlin.math.abs(pawns))
                if (text == "0.0") text else (if (pawns > 0) "+" else "-") + text
            }
            is Mate -> (if (sign * moves > 0) "+" else "-") + "M" + kotlin.math.abs(moves)
        }
    }
}

data class SearchInfo(val depth: Int, val score: Score, val pv: List<String>)

object Uci {
    /** Returns null for lines that carry no exact score and principal variation. */
    fun parseInfo(line: String): SearchInfo? {
        val t = line.trim().split(' ')
        if (t.firstOrNull() != "info" || "lowerbound" in t || "upperbound" in t) return null
        fun after(key: String): String? = t.indexOf(key).let { if (it >= 0) t.getOrNull(it + 1) else null }
        if ((after("multipv")?.toIntOrNull() ?: 1) != 1) return null
        val depth = after("depth")?.toIntOrNull() ?: return null
        val scoreAt = t.indexOf("score")
        if (scoreAt < 0) return null
        val number = t.getOrNull(scoreAt + 2)?.toIntOrNull() ?: return null
        val score = when (t[scoreAt + 1]) {
            "cp" -> Score.Cp(number)
            "mate" -> Score.Mate(number)
            else -> return null
        }
        val pvAt = t.indexOf("pv")
        if (pvAt < 0) return null
        return SearchInfo(depth, score, t.drop(pvAt + 1))
    }

    /** Converts a UCI principal variation to numbered SAN, stopping at the first illegal move. */
    fun pvToSan(start: Position, pv: List<String>, maxPlies: Int = 12): String {
        var position = start
        val out = StringBuilder()
        for ((i, uci) in pv.take(maxPlies).withIndex()) {
            val move = position.findMove(uci) ?: break
            if (position.whiteToMove) out.append(position.fullmove).append(". ")
            else if (i == 0) out.append(position.fullmove).append("... ")
            out.append(position.san(move)).append(' ')
            position = position.play(move)
        }
        return out.toString().trim()
    }
}
