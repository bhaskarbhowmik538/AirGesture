package com.bb.airgesture

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        fun tv(t: String, sz: Float = 15f) = TextView(this).apply { text = t; textSize = sz; setPadding(0, 12, 0, 12) }
        fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
        box.addView(tv("Air Gesture", 26f))
        status = tv("")
        box.addView(status)
        box.addView(btn("1. Enable accessibility service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        box.addView(btn("2. Start gesture control") { start() })
        box.addView(btn("Stop") { startService(Intent(this, CameraGestureService::class.java).setAction(CameraGestureService.ACTION_STOP)) })
        val inv = CheckBox(this).apply {
            text = "Invert scroll direction"
            isChecked = getSharedPreferences("p", 0).getBoolean("invert", false)
            setOnCheckedChangeListener { _, c -> getSharedPreferences("p", 0).edit().putBoolean("invert", c).apply() }
        }
        box.addView(inv)
        box.addView(tv("Gestures (hold hand upright, front camera):\n" +
            "• One finger up fast: swipe up, down fast: swipe down\n" +
            "• Thumbs up (hold 0.5s): double-tap = like\n" +
            "• Two fingers spread apart: zoom in, bring together: zoom out\n\n" +
            "Tip: move the finger quickly, return it slowly."))
        setContentView(box)
    }

    override fun onResume() {
        super.onResume()
        status.text = if (GestureAccessibilityService.instance != null) "Accessibility: ON" else "Accessibility: OFF (do step 1)"
    }

    private fun start() {
        val need = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(need.toTypedArray(), 1); return
        }
        ContextCompat.startForegroundService(this, Intent(this, CameraGestureService::class.java))
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start()
    }
}
