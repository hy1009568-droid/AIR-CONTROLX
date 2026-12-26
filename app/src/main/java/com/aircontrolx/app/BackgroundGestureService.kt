package com.aircontrolx.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.PI

class BackgroundGestureService : LifecycleService() {
    private var cameraProvider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private lateinit var cameraExecutor: ExecutorService
    private var lastFingerGesture: String? = null
    private var lastGestureAt = 0L
    private var cursorWasFist = false
    private var lastTimestamp = 0L
    @Volatile private var initializing = false
    @Volatile private var firstFrameSeen = false
    private var lastStatusMessage = ""
    private var lastStatusAt = 0L

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        if (handLandmarker == null && !initializing) {
            initializing = true
            cameraExecutor.execute { initializeHandTracking() }
        }
        return START_STICKY
    }

    private fun startAsForeground() {
        val stopIntent = Intent(this, BackgroundGestureService::class.java).apply { action = ACTION_STOP }
        val pendingStop = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AIR CONTROL X is active")
            .setContentText("Starting camera hand tracking...")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "STOP", pendingStop)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "AIR CONTROL X background tracking",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun initializeHandTracking() {
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.6f)
                .setMinHandPresenceConfidence(0.6f)
                .setMinTrackingConfidence(0.6f)
                .build()
            handLandmarker = HandLandmarker.createFromOptions(this, options)
            startCamera()
        } catch (error: Exception) {
            updateNotification("Hand tracking failed: ${error.javaClass.simpleName}: ${error.message ?: "model unavailable"}")
            stopSelf()
        } finally {
            initializing = false
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val analysis = ImageAnalysis.Builder()
                    // MediaPipe consumes a Bitmap. RGBA output avoids unsupported YUV bitmap conversions.
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(android.util.Size(480, 360))
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyzeFrame(imageProxy) }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                updateNotification("Camera connected; waiting for first frame...")
            } catch (error: Exception) {
                updateNotification("Camera unavailable: ${error.javaClass.simpleName}: ${error.message ?: "unknown error"}")
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        try {
            if (!firstFrameSeen) {
                firstFrameSeen = true
                updateNotification("Camera frames received; starting hand detection...")
            }
            val bitmap = imageProxy.toBitmap()
            val mpImage = BitmapImageBuilder(bitmap).build()
            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(imageProxy.imageInfo.rotationDegrees)
                .build()
            try {
                val now = SystemClock.elapsedRealtime()
                val timestamp = maxOf(now, lastTimestamp + 1)
                lastTimestamp = timestamp
                val result = handLandmarker?.detectForVideo(mpImage, imageOptions, timestamp)
                val landmarks = result?.landmarks()?.firstOrNull()
                if (landmarks == null || landmarks.size <= 20) {
                    GestureAccessibilityService.instance?.showCursor(false)
                    lastFingerGesture = null
                    cursorWasFist = false
                    showTrackingStatus("No hand detected. Show your hand to the camera.")
                    return
                }

                // Finger states: tip must be clearly above its PIP joint in camera coordinates.
                val indexUp = landmarks[8].y() < landmarks[6].y() - 0.025f
                val middleUp = landmarks[12].y() < landmarks[10].y() - 0.025f
                val ringUp = landmarks[16].y() < landmarks[14].y() - 0.025f
                val littleUp = landmarks[20].y() < landmarks[18].y() - 0.025f
                val openPalm = indexUp && middleUp && ringUp && littleUp
                val fist = !indexUp && !middleUp && !ringUp && !littleUp
                val accessibility = GestureAccessibilityService.instance

                if (openPalm) {
                    // Track the palm centre. Front-camera X is mirrored for natural cursor movement.
                    val palmX = (landmarks[0].x() + landmarks[5].x() + landmarks[9].x() +
                        landmarks[13].x() + landmarks[17].x()) / 5f
                    val palmY = (landmarks[0].y() + landmarks[5].y() + landmarks[9].y() +
                        landmarks[13].y() + landmarks[17].y()) / 5f
                    if (cursorWasFist) {
                        accessibility?.clickCursor()
                        showTrackingStatus("Palm opened: click.")
                    } else {
                        showTrackingStatus("Open palm: cursor tracking.")
                    }
                    cursorWasFist = false
                    accessibility?.showCursor(true)
                    accessibility?.moveCursor(1f - palmX, palmY)
                    lastFingerGesture = null
                    return
                }

                if (fist) {
                    accessibility?.showCursor(true)
                    cursorWasFist = true
                    lastFingerGesture = null
                    showTrackingStatus("Fist: cursor held. Open palm to click.")
                    return
                }

                // Single raised finger selects one swipe direction.
                val direction = when {
                    indexUp && !middleUp && !ringUp && !littleUp -> "up"
                    !indexUp && !middleUp && !ringUp && littleUp -> "down"
                    !indexUp && middleUp && !ringUp && !littleUp -> "left"
                    !indexUp && !middleUp && ringUp && !littleUp -> "right"
                    else -> null
                }

                if (direction == null) {
                    lastFingerGesture = null
                    showTrackingStatus("Show one finger at a time for directional swipe.")
                    return
                }

                accessibility?.showCursor(false)
                val currentTime = SystemClock.elapsedRealtime()
                if (direction != lastFingerGesture && currentTime - lastGestureAt >= 500L) {
                    if (accessibility == null) {
                        showTrackingStatus("Hand detected, but Accessibility is disconnected.")
                    } else {
                        val accepted = accessibility.scroll(direction)
                        showTrackingStatus(if (accepted) "${direction.uppercase()} finger swipe." else "Android rejected the gesture.")
                    }
                    lastGestureAt = currentTime
                    lastFingerGesture = direction
                }            } finally {
                mpImage.close()
                bitmap.recycle()
            }
        } catch (error: Exception) {
            showTrackingStatus("Frame error: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
        } finally {
            imageProxy.close()
        }
    }

    private fun showTrackingStatus(message: String) {
        val now = SystemClock.elapsedRealtime()
        if (message == lastStatusMessage && now - lastStatusAt < 2500L) return
        if (now - lastStatusAt < 1800L && message != lastStatusMessage) return
        lastStatusMessage = message
        lastStatusAt = now
        updateNotification(message)
    }

    private fun updateNotification(message: String) {
        val stopIntent = Intent(this, BackgroundGestureService::class.java).apply { action = ACTION_STOP }
        val pendingStop = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AIR CONTROL X")
            .setContentText(message)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "STOP", pendingStop)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        handLandmarker?.close()
        handLandmarker = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "air_control_x_tracking"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.aircontrolx.app.STOP_BACKGROUND_GESTURES"
    }
}

