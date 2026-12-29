package com.chesshelper.overlay.core

/** Square index: a1 = 0, h1 = 7, a8 = 56, h8 = 63. */
data class Move(val from: Int, val to: Int, val promotion: Char? = null) {
    val uci: String get() = squareName(from) + squareName(to) + (promotion?.toString() ?: "")
}

fun squareName(sq: Int): String = "" + ('a' + sq % 8) + ('1' + sq / 8)

fun parseSquare(s: String): Int? =
    if (s.length == 2 && s[0] in 'a'..'h' && s[1] in '1'..'8') (s[1] - '1') * 8 + (s[0] - 'a') else null

/** Immutable standard-chess position (Chess960 is not supported). ' ' marks an empty square. */
class Position private constructor(
    private val board: CharArray,
    val whiteToMove: Boolean,
    private val castling: String,
    private val epSquare: Int?,
    private val halfmove: Int,
    val fullmove: Int,
) {
    fun pieceAt(sq: Int): Char = board[sq]

    fun toFen(): String {
        val placement = (7 downTo 0).joinToString("/") { r ->
            val row = StringBuilder()
            var empty = 0
            for (f in 0..7) {
                val p = board[r * 8 + f]
                if (p == ' ') {
                    empty++
                } else {
                    if (empty > 0) row.append(empty)
                    empty = 0
                    row.append(p)
                }
            }
            if (empty > 0) row.append(empty)
            row.toString()
        }
        val side = if (whiteToMove) "w" else "b"
        val castle = castling.ifEmpty { "-" }
        val ep = epSquare?.let(::squareName) ?: "-"
        return "$placement $side $castle $ep $halfmove $fullmove"
    }

    fun inCheck(): Boolean = kingAttacked(board, whiteToMove)

    fun legalMoves(): List<Move> = pseudoMoves().filter { !kingAttacked(applyToBoard(it), whiteToMove) }

    fun findMove(uci: String): Move? = legalMoves().firstOrNull { it.uci == uci }

    fun play(move: Move): Position {
        val piece = board[move.from]
        val pawn = piece.lowercaseChar() == 'p'
        val capture = board[move.to] != ' ' || (pawn && move.to == epSquare)
        var rights = castling
        for (sq in intArrayOf(move.from, move.to)) {
            when (sq) {
                4 -> rights = rights.replace("K", "").replace("Q", "")
                60 -> rights = rights.replace("k", "").replace("q", "")
                0 -> rights = rights.replace("Q", "")
                7 -> rights = rights.replace("K", "")
                56 -> rights = rights.replace("q", "")
                63 -> rights = rights.replace("k", "")
            }
        }
        val next = applyToBoard(move)
        var ep: Int? = null
        if (pawn && kotlin.math.abs(move.to - move.from) == 16) {
            // Only record en passant when an enemy pawn can actually use it.
            val enemy = if (whiteToMove) 'p' else 'P'
            val file = move.to % 8
            if ((file > 0 && next[move.to - 1] == enemy) || (file < 7 && next[move.to + 1] == enemy)) {
                ep = (move.from + move.to) / 2
            }
        }
        return Position(
            next, !whiteToMove, rights, ep,
            if (pawn || capture) 0 else halfmove + 1,
            if (whiteToMove) fullmove else fullmove + 1,
        )
    }

    /** Standard algebraic notation for a legal move. */
    fun san(move: Move): String {
        val piece = board[move.from].uppercaseChar()
        val after = play(move)
        val suffix = if (!after.inCheck()) "" else if (after.legalMoves().isEmpty()) "#" else "+"
        if (piece == 'K' && kotlin.math.abs(move.to - move.from) == 2) {
            return (if (move.to > move.from) "O-O" else "O-O-O") + suffix
        }
        val capture = board[move.to] != ' ' || (piece == 'P' && move.to == epSquare)
        val out = StringBuilder()
        if (piece == 'P') {
            if (capture) out.append('a' + move.from % 8)
        } else {
            out.append(piece)
            val rivals = legalMoves().filter {
                it.to == move.to && it.from != move.from && board[it.from] == board[move.from]
            }
            if (rivals.isNotEmpty()) {
                when {
                    rivals.none { it.from % 8 == move.from % 8 } -> out.append('a' + move.from % 8)
                    rivals.none { it.from / 8 == move.from / 8 } -> out.append('1' + move.from / 8)
                    else -> out.append(squareName(move.from))
                }
            }
        }
        if (capture) out.append('x')
        out.append(squareName(move.to))
        move.promotion?.let { out.append('=').append(it.uppercaseChar()) }
        return out.append(suffix).toString()
    }

    private fun applyToBoard(move: Move): CharArray {
        val next = board.copyOf()
        val piece = next[move.from]
        val kind = piece.lowercaseChar()
        if (kind == 'p' && move.to == epSquare) next[move.to + if (whiteToMove) -8 else 8] = ' '
        next[move.from] = ' '
        next[move.to] = move.promotion?.let { if (whiteToMove) it.uppercaseChar() else it } ?: piece
        if (kind == 'k' && kotlin.math.abs(move.to - move.from) == 2) {
            val kingSide = move.to > move.from
            val rookFrom = if (kingSide) move.from + 3 else move.from - 4
            val rookTo = if (kingSide) move.from + 1 else move.from - 1
            next[rookTo] = next[rookFrom]
            next[rookFrom] = ' '
        }
        return next
    }

    private fun pseudoMoves(): List<Move> {
        val moves = ArrayList<Move>(64)
        for (from in 0..63) {
            val piece = board[from]
            if (piece == ' ' || piece.isUpperCase() != whiteToMove) continue
            val f = from % 8
            val r = from / 8
            fun add(tf: Int, tr: Int): Boolean {
                if (tf !in 0..7 || tr !in 0..7) return false
                val to = tr * 8 + tf
                val target = board[to]
                if (target == ' ') {
                    moves.add(Move(from, to))
                    return true
                }
                if (target.isUpperCase() != whiteToMove) moves.add(Move(from, to))
                return false
            }
            fun slide(dirs: Array<IntArray>) {
                for (d in dirs) {
                    var i = 1
                    while (add(f + d[0] * i, r + d[1] * i)) i++
                }
            }
            when (piece.lowercaseChar()) {
                'n' -> KNIGHT.forEach { add(f + it[0], r + it[1]) }
                'b' -> slide(DIAGONAL)
                'r' -> slide(STRAIGHT)
                'q' -> {
                    slide(DIAGONAL)
                    slide(STRAIGHT)
                }
                'k' -> {
                    (DIAGONAL + STRAIGHT).forEach { add(f + it[0], r + it[1]) }
                    addCastling(from, moves)
                }
                'p' -> {
                    val dir = if (whiteToMove) 1 else -1
                    val start = if (whiteToMove) 1 else 6
                    val tr = r + dir
                    if (tr !in 0..7) continue
                    fun addPawn(to: Int) {
                        if (to / 8 == 0 || to / 8 == 7) {
                            for (p in "qrbn") moves.add(Move(from, to, p))
                        } else {
                            moves.add(Move(from, to))
                        }
                    }
                    if (board[tr * 8 + f] == ' ') {
                        addPawn(tr * 8 + f)
                        if (r == start && board[(r + 2 * dir) * 8 + f] == ' ') moves.add(Move(from, (r + 2 * dir) * 8 + f))
                    }
                    for (tf in intArrayOf(f - 1, f + 1)) {
                        if (tf !in 0..7) continue
                        val to = tr * 8 + tf
                        val target = board[to]
                        if ((target != ' ' && target.isUpperCase() != whiteToMove) || to == epSquare) addPawn(to)
                    }
                }
            }
        }
        return moves
    }

    private fun addCastling(from: Int, moves: MutableList<Move>) {
        val home = if (whiteToMove) 4 else 60
        if (from != home || attacked(board, home, !whiteToMove)) return
        if (castling.contains(if (whiteToMove) 'K' else 'k') &&
            board[home + 1] == ' ' && board[home + 2] == ' ' && !attacked(board, home + 1, !whiteToMove)
        ) moves.add(Move(home, home + 2))
        if (castling.contains(if (whiteToMove) 'Q' else 'q') &&
            board[home - 1] == ' ' && board[home - 2] == ' ' && board[home - 3] == ' ' &&
            !attacked(board, home - 1, !whiteToMove)
        ) moves.add(Move(home, home - 2))
    }

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        private val KNIGHT = arrayOf(
            intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(2, -1), intArrayOf(1, -2),
            intArrayOf(-1, -2), intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, 2),
        )
        private val DIAGONAL = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
        private val STRAIGHT = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

        private fun attacked(board: CharArray, sq: Int, byWhite: Boolean): Boolean {
            val f = sq % 8
            val r = sq / 8
            fun piece(tf: Int, tr: Int): Char = if (tf in 0..7 && tr in 0..7) board[tr * 8 + tf] else ' '
            fun own(c: Char) = if (byWhite) c.uppercaseChar() else c
            val pawnRank = if (byWhite) r - 1 else r + 1
            if (piece(f - 1, pawnRank) == own('p') || piece(f + 1, pawnRank) == own('p')) return true
            if (KNIGHT.any { piece(f + it[0], r + it[1]) == own('n') }) return true
            if ((DIAGONAL + STRAIGHT).any { piece(f + it[0], r + it[1]) == own('k') }) return true
            fun ray(dirs: Array<IntArray>, slider: Char): Boolean = dirs.any { d ->
                var tf = f + d[0]
                var tr = r + d[1]
                while (tf in 0..7 && tr in 0..7 && board[tr * 8 + tf] == ' ') {
                    tf += d[0]
                    tr += d[1]
                }
                val p = piece(tf, tr)
                p == own(slider) || p == own('q')
            }
            return ray(DIAGONAL, 'b') || ray(STRAIGHT, 'r')
        }

        private fun kingAttacked(board: CharArray, white: Boolean): Boolean {
            val king = board.indexOf(if (white) 'K' else 'k')
            return king >= 0 && attacked(board, king, !white)
        }

        /**
         * Parses and validates a FEN. Illegal positions are rejected because they can crash the engine.
         * @throws IllegalArgumentException with a readable reason.
         */
        fun fromFen(fen: String): Position {
            require(fen.length <= 120) { "FEN is too long" }
            val parts = fen.trim().split(Regex("\\s+"))
            require(parts.size >= 2) { "FEN needs at least a board and the side to move" }

            val board = CharArray(64) { ' ' }
            val ranks = parts[0].split("/")
            require(ranks.size == 8) { "FEN board needs 8 ranks" }
            ranks.forEachIndexed { i, row ->
                var file = 0
                for (c in row) {
                    if (c in '1'..'8') {
                        file += c - '0'
                    } else {
                        require(c in "pnbrqkPNBRQK" && file < 8) { "Bad character or rank length: '$row'" }
                        board[(7 - i) * 8 + file] = c
                        file++
                    }
                }
                require(file == 8) { "Rank '$row' does not have 8 squares" }
            }

            for (white in listOf(true, false)) {
                val own = board.filter { it != ' ' && it.isUpperCase() == white }.map { it.lowercaseChar() }
                val name = if (white) "White" else "Black"
                fun count(c: Char) = own.count { it == c }
                require(count('k') == 1) { "$name needs exactly one king" }
                val promoted = maxOf(0, count('q') - 1) + maxOf(0, count('r') - 2) +
                    maxOf(0, count('b') - 2) + maxOf(0, count('n') - 2)
                require(count('p') + promoted <= 8) { "$name has an impossible number of pieces" }
            }
            require((0..7).none { board[it].lowercaseChar() == 'p' || board[56 + it].lowercaseChar() == 'p' }) {
                "Pawns cannot be on the first or last rank"
            }

            require(parts[1] == "w" || parts[1] == "b") { "Side to move must be w or b" }
            val whiteToMove = parts[1] == "w"
            require(!kingAttacked(board, !whiteToMove)) { "The side that just moved is still in check" }

            // Drop castling rights that the piece placement cannot support.
            val requested = parts.getOrElse(2) { "-" }
            val castling = "KQkq".filter { right ->
                val white = right.isUpperCase()
                val king = if (white) 4 else 60
                val rook = if (right.lowercaseChar() == 'k') king + 3 else king - 4
                requested.contains(right) &&
                    board[king] == (if (white) 'K' else 'k') && board[rook] == (if (white) 'R' else 'r')
            }

            val ep = parseSquare(parts.getOrElse(3) { "-" })?.takeIf { sq ->
                val dir = if (whiteToMove) -8 else 8
                sq / 8 == (if (whiteToMove) 5 else 2) && board[sq] == ' ' && board[sq - dir] == ' ' &&
                    board[sq + dir] == (if (whiteToMove) 'p' else 'P')
            }
            val halfmove = parts.getOrNull(4)?.toIntOrNull()?.coerceIn(0, 100) ?: 0
            val fullmove = parts.getOrNull(5)?.toIntOrNull()?.coerceIn(1, 9999) ?: 1
            return Position(board, whiteToMove, castling, ep, halfmove, fullmove)
        }
    }
}
