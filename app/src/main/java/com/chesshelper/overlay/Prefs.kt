package com.chesshelper.overlay

import android.content.Context

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("helper", Context.MODE_PRIVATE)

    var depth: Int
        get() = store.getInt("depth", 18)
        set(v) = store.edit().putInt("depth", v).apply()

    var blackAtBottom: Boolean
        get() = store.getBoolean("black", false)
        set(v) = store.edit().putBoolean("black", v).apply()

    var lastFen: String?
        get() = store.getString("fen", null)
        set(v) = store.edit().putString("fen", v).apply()

    fun getInts(key: String): IntArray? =
        store.getString(key, null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.toIntArray()

    fun putInts(key: String, vararg values: Int) = store.edit().putString(key, values.joinToString(",")).apply()
}
