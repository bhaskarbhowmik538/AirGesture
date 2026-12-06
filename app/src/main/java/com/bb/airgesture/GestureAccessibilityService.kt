package com.bb.airgesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Intent
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class GestureAccessibilityService : AccessibilityService() {
    companion object { @Volatile var instance: GestureAccessibilityService? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun run(g: GestureDescription) {
        Handler(Looper.getMainLooper()).post { dispatchGesture(g, null, null) }
    }
    private val w get() = resources.displayMetrics.widthPixels.toFloat()
    private val h get() = resources.displayMetrics.heightPixels.toFloat()

    fun swipe(up: Boolean) {
        val p = Path()
        if (up) { p.moveTo(w / 2, h * 0.72f); p.lineTo(w / 2, h * 0.28f) }
        else { p.moveTo(w / 2, h * 0.28f); p.lineTo(w / 2, h * 0.72f) }
        run(GestureDescription.Builder().addStroke(StrokeDescription(p, 0, 220)).build())
    }

    fun doubleTap() {
        val p = Path().apply { moveTo(w / 2, h / 2) }
        run(GestureDescription.Builder()
            .addStroke(StrokeDescription(p, 0, 40))
            .addStroke(StrokeDescription(p, 120, 40)).build())
    }

    fun pinch(zoomIn: Boolean) {
        val cx = w / 2; val cy = h / 2
        val near = w * 0.08f; val far = w * 0.35f
        val a = Path(); val b = Path()
        if (zoomIn) { a.moveTo(cx - near, cy); a.lineTo(cx - far, cy); b.moveTo(cx + near, cy); b.lineTo(cx + far, cy) }
        else { a.moveTo(cx - far, cy); a.lineTo(cx - near, cy); b.moveTo(cx + far, cy); b.lineTo(cx + near, cy) }
        run(GestureDescription.Builder()
            .addStroke(StrokeDescription(a, 0, 400))
            .addStroke(StrokeDescription(b, 0, 400)).build())
    }
}
