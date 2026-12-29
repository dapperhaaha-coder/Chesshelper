# Chess Helper

Floating Stockfish 19 analysis for your own Android chess game. Kotlin, Android 8.0+ (targets Android 13).
The app has no internet permission; analysis runs entirely on the phone.

## Build the APK

The first build needs internet: it downloads the pinned Stockfish 19 sources and its network
(`nn-1a298aa575a0.nnue`, about 98 MB, checksum verified) into `third_party/`. Expect an APK of 100 MB or so.

**Android Studio**

1. Open the `ChessHelper` folder. Use JDK 17 (the bundled one is fine).
2. SDK Manager: install **Android SDK Platform 34**, and under SDK Tools tick *Show Package Details*
   and install **NDK 27.2.12479018**.
3. Let Gradle sync, then **Build > Build APK(s)**.
4. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

Command line: `./gradlew testDebugUnitTest assembleDebug`

**Without a computer (GitHub Actions)**

Put the contents of this folder, including the hidden `.github` folder, at the root of a GitHub repository.
Open **Actions > Build APK**, wait for it to finish, and download the `ChessHelper-apk` artifact.

## First run

1. Install the APK and open Chess Helper.
2. Grant *Display over other apps*, then notifications.
3. Tap **Start floating helper**. A green knight bubble appears.
4. Tap **Open test board** and make some moves: arrows follow each position.
5. Tap the bubble for the panel. Drag the title bar to move it and the lower-right corner to resize it.

Panel: **Start / Stop** analysis, **Close** the helper, **Flip** your colour (the arrow shows only on your turn), **Align** the arrows,
**Paste FEN**, and a **depth limit** slider (1-30). Scores are from White's view: `+` favours White.

For a game that does not report its board position, tap **Align**, drag the blue grid over the board,
resize it from the lower-right corner, then tap **Done**. Portrait and landscape are saved separately.

The helper cannot see moves made on screen: the arrow updates only when your game sends a new FEN
(see below), or when you paste one.

## Connect your chess game

Send this broadcast whenever the position changes (and when the board is first shown):

```kotlin
fun sendToHelper(context: Context, boardView: View, fen: String, blackAtBottom: Boolean) {
    val origin = IntArray(2)
    boardView.getLocationOnScreen(origin)
    context.sendBroadcast(
        Intent("com.chesshelper.overlay.action.FEN")
            .setPackage("com.chesshelper.overlay")
            .putExtra("fen", fen)
            .putExtra("orientation", if (blackAtBottom) "black" else "white")
            .putExtra("board_left", origin[0])      // optional: aligns arrows automatically
            .putExtra("board_top", origin[1])
            .putExtra("board_size", boardView.width) // width of the 8x8 squares, without borders
    )
}
```

The helper must already be running. Any app on the phone can send this broadcast; it can only change
what is analysed.

From a computer:

```
adb shell am broadcast -a com.chesshelper.overlay.action.FEN -p com.chesshelper.overlay \
  --es fen "'r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq - 3 3'" --es orientation white
```

## How it works

| File | Role |
|---|---|
| `core/Position.kt` | FEN validation, legal moves, algebraic notation |
| `core/AnalysisController.kt` | One persistent engine process, spoken to in UCI |
| `OverlayService.kt` | Bubble, panel, arrow and alignment windows; FEN receiver |
| `app/build.gradle.kts` | Downloads Stockfish and compiles it with the NDK |

Efficiency: up to 4 threads (half the cores), 32 MB hash, search stops at the depth limit and when the
screen is off. ARM phones with dot-product support get a faster binary.
The first launch copies the network out of the APK, which takes a few seconds and about 100 MB of storage.

## Limits

- Standard chess only (no Chess960).
- On Android 12+, the arrow layer is slightly translucent so that touches reach the game.
- Arrows stay on screen until you tap **Stop** or close the helper, even if you leave the game.
- Some phones stop background services aggressively; exempt the app from battery optimisation if it disappears.

## License

Stockfish is GPLv3 (https://github.com/official-stockfish/Stockfish). If you distribute an APK containing it,
you must also offer the corresponding source under the GPL.
