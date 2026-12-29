package com.chesshelper.overlay

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.chesshelper.overlay.core.Position

class MainActivity : Activity() {
    private lateinit var permissionStatus: TextView
    private lateinit var fen: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            fitsSystemWindows = true
        }

        fun button(title: String, action: () -> Unit) {
            column.addView(Button(this).apply {
                text = title
                setOnClickListener { action() }
            })
        }

        permissionStatus = TextView(this)
        column.addView(permissionStatus)
        button("1. Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("2. Allow notifications (Android 13+)") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        fen = EditText(this).apply {
            hint = "FEN position"
            setText(Prefs(this@MainActivity).lastFen ?: Position.START_FEN)
        }
        column.addView(fen)
        button("3. Start floating helper") { start() }
        button("Open test board") { startActivity(Intent(this, TestBoardActivity::class.java)) }
        button("Close floating helper") { stopService(Intent(this, OverlayService::class.java)) }
        column.addView(TextView(this).apply {
            text = "\nStockfish 19 runs on this phone; no internet is used.\n" +
                "Stockfish is GPLv3 software: github.com/official-stockfish/Stockfish"
        })
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        val overlay = if (Settings.canDrawOverlays(this)) "granted" else "NOT granted"
        val notifications = if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) "granted" else "not granted (optional)"
        permissionStatus.text = "Overlay permission: $overlay\nNotifications: $notifications"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onResume()
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow display over other apps first", Toast.LENGTH_LONG).show()
            return
        }
        val text = fen.text.toString().trim()
        try {
            Position.fromFen(text)
        } catch (e: IllegalArgumentException) {
            fen.error = e.message
            return
        }
        startForegroundService(Intent(this, OverlayService::class.java).putExtra(FenContract.EXTRA_FEN, text))
    }
}
