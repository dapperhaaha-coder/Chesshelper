package com.chesshelper.overlay

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException

object EngineFiles {
    /** The engine binary for this CPU, installed by Android next to the app's libraries. */
    fun binary(context: Context): File {
        val dir = context.applicationInfo.nativeLibraryDir
        val dotProduct = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" &&
            runCatching { File("/proc/cpuinfo").readText().contains("asimddp") }.getOrDefault(false)
        val best = File(dir, "libstockfish_dotprod.so")
        return if (dotProduct && best.exists()) best else File(dir, "libstockfish.so")
    }

    /** Copies the network out of the APK on first run. Call off the main thread. */
    fun network(context: Context): File {
        val target = File(context.noBackupFilesDir, BuildConfig.NNUE_NAME)
        if (target.exists()) return target // only ever created by a complete copy
        context.noBackupFilesDir.listFiles()?.forEach { if (it.name.startsWith("nn-")) it.delete() }
        val part = File(target.path + ".part")
        context.assets.open(BuildConfig.NNUE_NAME).use { input ->
            part.outputStream().use { input.copyTo(it, 1 shl 16) }
        }
        if (!part.renameTo(target)) throw IOException("Could not save the engine network")
        return target
    }

    fun options(network: File): Map<String, String> {
        val cores = Runtime.getRuntime().availableProcessors()
        return mapOf(
            "Threads" to (cores / 2).coerceIn(1, 4).toString(), // leave room for the game
            "Hash" to "32",
            "EvalFile" to network.absolutePath,
        )
    }
}
