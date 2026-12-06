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
    private val hist = ArrayDeque<Triple<Long, Float, Float>>()

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("g", "Gesture control", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotif("Starting…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        else startForeground(1, n)

        try {
            val opts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.3f)
                .setMinHandPresenceConfidence(0.3f)
                .setMinTrackingConfidence(0.3f)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener { r, _ -> onResult(r) }
                .setErrorListener { }
                .build()
            landmarker = HandLandmarker.createFromOptions(this, opts)
            startCamera()
        } catch (e: Throwable) {
            nm.notify(1, buildNotif("Error: " + (e.message ?: e.javaClass.simpleName)))
        }
    }


    private fun buildNotif(text: String): Notification {
        val stop = android.app.PendingIntent.getService(this, 0,
            Intent(this, CameraGestureService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "g")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Air Gesture")
            .setContentText(text)
            .addAction(0, "Stop", stop).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    private fun label(m: Int) = when (m) {
        1 -> "👍 Thumbs up"; 2 -> "↕ Move hand up/down to scroll"; 3 -> "✌ Spread/close two fingers to zoom"; else -> "Hand seen"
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
                .setTargetResolution(android.util.Size(320, 240))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec) { proxy ->
                try {
                    val bmp = proxy.toBitmap()
                    val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
                    val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    landmarker?.detectAsync(BitmapImageBuilder(rot).build(), SystemClock.uptimeMillis())
                } catch (e: Throwable) {
                } finally { proxy.close() }
            }
            try {
                val p = f.get(); p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                getSystemService(NotificationManager::class.java).notify(1, buildNotif("Camera on. Show your hand"))
            } catch (e: Throwable) {
                getSystemService(NotificationManager::class.java).notify(1, buildNotif("Camera error: " + (e.message ?: e.javaClass.simpleName)))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private var raw = 0
    private var rawCount = 0
    private var ignoreUntil = 0L
    private var lastDbg = 0L
    private var lastEvent = "-"
    private var frames = 0
    private var fpsBase = 0L

    private fun onResult(r: HandLandmarkerResult) {
        val now = SystemClock.uptimeMillis()
        val hands = r.landmarks()
        val nm = getSystemService(NotificationManager::class.java)
        if (hands.isEmpty()) {
            if (mode != -1) { mode = -1; hist.clear(); baseRatio = -1f; raw = -1; rawCount = 0; nm.notify(1, buildNotif("No hand")) }
            return
        }
        frames++
        val l = hands[0]
        fun d(a: Int, b: Int) = hypot(l[a].x() - l[b].x(), l[a].y() - l[b].y())
        fun ext(t: Int, p: Int) = d(0, t) > d(0, p) * 1.1f
        val idx = ext(8, 6); val mid = ext(12, 10); val ring = ext(16, 14); val pin = ext(20, 18)
        val size = d(0, 9).coerceAtLeast(0.02f)
        val thumbUp = (l[3].y() - l[4].y()) / size > 0.15f && d(0, 4) > d(0, 3) * 1.05f &&
                l[4].y() < l[8].y() && l[4].y() < l[12].y() && !idx && !mid && !ring && !pin
        val ringLow = d(0, 16) < d(0, 12) * 0.9f
        val pinLow = d(0, 20) < d(0, 12) * 0.9f
        val twoFingers = idx && mid && ringLow && pinLow
        val rawMode = when {
            thumbUp -> 1
            twoFingers -> 3
            mode == 3 && idx && mid -> 3
            else -> 2
        }
        if (now - lastDbg > 600) {
            val fps = frames * 1000 / (now - fpsBase).coerceAtLeast(1)
            frames = 0; fpsBase = now; lastDbg = now
            nm.notify(1, buildNotif(label(mode) + " | last: " + lastEvent + " | " + fps + "fps [I" + (if (idx) 1 else 0) + " M" + (if (mid) 1 else 0) +
                " R" + (if (ringLow) 0 else 1) + " P" + (if (pinLow) 0 else 1) + "]"))
        }
        if (rawMode == raw) rawCount++ else { raw = rawMode; rawCount = 1 }
        if (rawCount >= 3 && raw != mode) {
            mode = raw; hist.clear(); thumbSince = now; baseRatio = -1f; ignoreUntil = now + 250
            nm.notify(1, buildNotif(label(mode)))
        }
        val svc = GestureAccessibilityService.instance ?: return
        val invert = getSharedPreferences("p", 0).getBoolean("invert", false)
        when (mode) {
            1 -> if (now - thumbSince > 450 && now - lastAct > 1200) {
                lastAct = now; svc.doubleTap(); lastEvent = "👍 Like"; nm.notify(1, buildNotif(lastEvent))
            }
            2 -> {
                val cy = (l[0].y() + l[5].y() + l[9].y() + l[13].y() + l[17].y()) / 5f
                val cx = (l[0].x() + l[5].x() + l[9].x() + l[13].x() + l[17].x()) / 5f
                hist.addLast(Triple(now, cx, cy))
                while (hist.isNotEmpty() && now - hist.first().first > 400) hist.removeFirst()
                if (hist.size >= 2 && now > ignoreUntil) {
                    val dy = (cy - hist.first().third) / size
                    val dx = (cx - hist.first().second) / size
                    if (abs(dy) > 0.28f && abs(dy) > abs(dx) * 1.5f) {
                        ignoreUntil = now + 700; hist.clear()
                        svc.swipe((dy < 0) != invert)
                        lastEvent = if (dy < 0) "⬆ Up" else "⬇ Down"; nm.notify(1, buildNotif(lastEvent))
                    }
                }
            }
            3 -> {
                val ratio = d(8, 12) / size
                if (baseRatio < 0) baseRatio = ratio
                else if (now - lastAct > 500) {
                    if (ratio > baseRatio * 1.25f) { lastAct = now; svc.pinch(true); baseRatio = ratio; lastEvent = "➕ Zoom in"; nm.notify(1, buildNotif(lastEvent)) }
                    else if (ratio < baseRatio * 0.8f) { lastAct = now; svc.pinch(false); baseRatio = ratio; lastEvent = "➖ Zoom out"; nm.notify(1, buildNotif(lastEvent)) }
                }
            }
        }
    }
}
