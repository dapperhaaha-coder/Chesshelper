package com.chesshelper.overlay.core

/** Maps squares to pixel centres inside a square board of the given size. */
object BoardGeometry {
    fun centre(square: Int, size: Float, blackAtBottom: Boolean): Pair<Float, Float> {
        val file = square % 8
        val rank = square / 8
        val column = if (blackAtBottom) 7 - file else file
        val row = if (blackAtBottom) rank else 7 - rank
        return (column + 0.5f) * size / 8 to (row + 0.5f) * size / 8
    }

    /** Inverse of [centre]; null when the point is outside the board. */
    fun squareAt(x: Float, y: Float, size: Float, blackAtBottom: Boolean): Int? {
        if (x < 0 || y < 0 || x >= size || y >= size) return null
        val column = (x * 8 / size).toInt()
        val row = (y * 8 / size).toInt()
        val file = if (blackAtBottom) 7 - column else column
        val rank = if (blackAtBottom) row else 7 - row
        return rank * 8 + file
    }
}
