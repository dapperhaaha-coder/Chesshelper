package com.chesshelper.overlay

/** The broadcast your chess game sends. See README.md. */
object FenContract {
    const val ACTION = "com.chesshelper.overlay.action.FEN"
    const val EXTRA_FEN = "fen"
    const val EXTRA_ORIENTATION = "orientation" // "white" or "black": the side at the bottom
    const val EXTRA_BOARD_LEFT = "board_left" // screen pixels
    const val EXTRA_BOARD_TOP = "board_top"
    const val EXTRA_BOARD_SIZE = "board_size"
}
