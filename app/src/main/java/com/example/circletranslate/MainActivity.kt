package com.example.circletranslate

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, ScreenTranslateService::class.java)
                .putExtra("RESULT_CODE", result.resultCode)
                .putExtra("DATA", result.data)
            ContextCompat.startForegroundService(this, intent)
            moveTaskToBack(true)
        }
    }

    private val notificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 128, 64, 64)
        }
        val info = TextView(this).apply {
            text = "Real-time screen translator (Chinese to English).\nGrant overlay and screen capture permissions to start."
            textSize = 16f
            setPadding(0, 0, 0, 48)
        }
        val start = Button(this).apply {
            text = "Start Real-Time Translate"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                } else {
                    val manager = getSystemService(MediaProjectionManager::class.java)
                    captureLauncher.launch(manager.createScreenCaptureIntent())
                }
            }
        }
        val stop = Button(this).apply {
            text = "Stop Translator"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenTranslateService::class.java))
            }
        }
        layout.addView(info)
        layout.addView(start)
        layout.addView(stop)
        setContentView(layout)
    }
}
