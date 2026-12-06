package com.bb.airgesture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

class CameraGestureService : LifecycleService() {
    companion object { const val ACTION_STOP = "stop" }

    private var landmarker: HandLandmarker? = null
    private val exec = Executors.newSingleThreadExecutor()
    private var mode = 0
    private var lastAct = 0L
    private var thumbSince = 0L
    private var baseRatio = -1f
    private val hist = ArrayDeque<Pair<Long, Float>>()

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("g", "Gesture control", NotificationManager.IMPORTANCE_LOW))
        val stop = android.app.PendingIntent.getService(this, 0,
            Intent(this, CameraGestureService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, "g")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Air Gesture is watching your hand")
            .addAction(0, "Stop", stop).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        else startForeground(1, n)

        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
            .setNumHands(1)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setResultListener { r, _ -> onResult(r) }
            .setErrorListener { }
            .build()
        landmarker = HandLandmarker.createFromOptions(this, opts)
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        landmarker?.close(); exec.shutdown(); super.onDestroy()
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec) { proxy ->
                val bmp = proxy.toBitmap()
                val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
                val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                proxy.close()
                landmarker?.detectAsync(BitmapImageBuilder(rot).build(), SystemClock.uptimeMillis())
            }
            val p = f.get(); p.unbindAll()
            p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onResult(r: HandLandmarkerResult) {
        val now = SystemClock.uptimeMillis()
        val hands = r.landmarks()
        if (hands.isEmpty()) { mode = 0; hist.clear(); baseRatio = -1f; return }
        val l = hands[0]
        fun up(t: Int, p: Int) = l[t].y() < l[p].y() - 0.015f
        fun d(a: Int, b: Int) = hypot(l[a].x() - l[b].x(), l[a].y() - l[b].y())
        val idx = up(8, 6); val mid = up(12, 10); val ring = up(16, 14); val pin = up(20, 18)
        val thumbUp = l[4].y() < l[3].y() && l[3].y() < l[2].y() && l[4].y() < l[5].y() - 0.04f &&
                !idx && !mid && !ring && !pin
        val newMode = when {
            thumbUp -> 1
            idx && !mid && !ring && !pin -> 2
            idx && mid && !ring && !pin -> 3
            else -> 0
        }
        if (newMode != mode) { mode = newMode; hist.clear(); thumbSince = now; baseRatio = -1f }
        val svc = GestureAccessibilityService.instance ?: return
        val invert = getSharedPreferences("p", 0).getBoolean("invert", false)
        when (mode) {
            1 -> if (now - thumbSince > 500 && now - lastAct > 1500) { lastAct = now; svc.doubleTap() }
            2 -> {
                hist.addLast(now to l[8].y())
                while (hist.isNotEmpty() && now - hist.first().first > 350) hist.removeFirst()
                val dy = l[8].y() - hist.first().second
                if (now - lastAct > 1000 && abs(dy) > 0.12f) {
                    lastAct = now; hist.clear()
                    svc.swipe((dy < 0) != invert)
                }
            }
            3 -> {
                val ratio = d(8, 12) / d(0, 9).coerceAtLeast(0.01f)
                if (baseRatio < 0) baseRatio = ratio
                else if (now - lastAct > 800) {
                    if (ratio > baseRatio * 1.4f) { lastAct = now; svc.pinch(true); baseRatio = ratio }
                    else if (ratio < baseRatio * 0.65f) { lastAct = now; svc.pinch(false); baseRatio = ratio }
                }
            }
        }
    }
}
