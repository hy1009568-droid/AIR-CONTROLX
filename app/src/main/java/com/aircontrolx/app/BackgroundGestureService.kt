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
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean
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
import android.view.Surface
import android.view.WindowManager

class BackgroundGestureService : LifecycleService() {
    private var cameraProvider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private lateinit var cameraExecutor: ExecutorService
    private var lastFingerGesture: String? = null
    private var candidateFingerGesture: String? = null
    private var candidateFingerFrames = 0
    private var neutralFingerFrames = 0
    private var lastGestureAt = 0L
    private var cursorWasFist = false
    private lateinit var faceExecutor: ExecutorService
    private var faceDetector: FaceDetector? = null
    private val faceDetectionInFlight = AtomicBoolean(false)
    private val blinkEvent = AtomicBoolean(false)
    @Volatile private var lastFaceDetectionAt = 0L
    private var eyesClosedSince = 0L
    private var blinkLatched = false
    private var lastBlinkAt = 0L
    private var filteredCursorX = 0f
    private var filteredCursorY = 0f
    private var cursorFilterReady = false
    private var lastTimestamp = 0L
    @Volatile private var initializing = false
    @Volatile private var firstFrameSeen = false
    private var lastStatusMessage = ""
    private var lastStatusAt = 0L

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        faceExecutor = Executors.newSingleThreadExecutor()
        val faceOptions = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .build()
        faceDetector = FaceDetection.getClient(faceOptions)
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
                    .setTargetResolution(android.util.Size(320, 240))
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

                // Estimate extension from wrist-to-tip distance relative to wrist-to-PIP.
                // Unlike a simple Y comparison, this is much less sensitive to hand tilt.
                val wrist = landmarks[0]
                val indexUp = isFingerExtended(wrist, landmarks[8], landmarks[6])
                val middleUp = isFingerExtended(wrist, landmarks[12], landmarks[10])
                val ringUp = isFingerExtended(wrist, landmarks[16], landmarks[14])
                val littleUp = isFingerExtended(wrist, landmarks[20], landmarks[18])
                val openPalm = indexUp && middleUp && ringUp && littleUp
                val fist = !indexUp && !middleUp && !ringUp && !littleUp
                val accessibility = GestureAccessibilityService.instance

                // Air keyboard takes exclusive control only while its own mode is enabled
                // and the IME is visible. Normal cursor/swipe gestures remain unchanged otherwise.
                if (AirTypingController.airModeEnabled && AirTypingController.isListening()) {
                    val indexTip = landmarks[8]
                    detectLongBlink(bitmap, imageProxy.imageInfo.rotationDegrees)
                    val blink = blinkEvent.getAndSet(false)
                    accessibility?.showCursor(false)
                    AirTypingController.publish(indexTip.x(), indexTip.y(), blink)
                    showTrackingStatus(if (blink) "Air Keyboard: long blink detected." else "Air Keyboard: point at a key; long blink to type.")
                    return
                }

                val cursorEnabled = getSharedPreferences("air_control_x_settings", MODE_PRIVATE)
                    .getBoolean("cursor_enabled", true)

                if (openPalm) {
                    if (!cursorEnabled) {
                        accessibility?.showCursor(false)
                        cursorWasFist = false
                        candidateFingerGesture = null
                        candidateFingerFrames = 0
                        neutralFingerFrames = 0
                        lastFingerGesture = null
                        showTrackingStatus("Cursor OFF: finger swipes remain active.")
                        return
                    }
                    // Use the MCP line as the palm centre; wrist-based averaging makes
                    // cursor movement feel sluggish and pulls it toward the wrist.
                    val palmX = (landmarks[5].x() + landmarks[9].x() +
                        landmarks[13].x() + landmarks[17].x()) / 4f
                    val palmY = (landmarks[5].y() + landmarks[9].y() +
                        landmarks[13].y() + landmarks[17].y()) / 4f
                    // Base mapping calibrated for portrait orientation. Apply the
                    // current Android display rotation so the pointer follows the screen
                    // when the phone switches between portrait and landscape.
                    val baseX = (1f - palmY).coerceIn(0.02f, 0.98f)
                    val baseY = (1f - palmX).coerceIn(0.03f, 0.97f)
                    val displayRotation = (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
                    val rotated = when (displayRotation) {
                        Surface.ROTATION_90 -> (1f - baseY) to baseX
                        Surface.ROTATION_180 -> (1f - baseX) to (1f - baseY)
                        Surface.ROTATION_270 -> baseY to (1f - baseX)
                        else -> baseX to baseY
                    }
                    val targetX = rotated.first.coerceIn(0.02f, 0.98f)
                    val targetY = rotated.second.coerceIn(0.03f, 0.97f)
                    if (!cursorFilterReady) {
                        filteredCursorX = targetX
                        filteredCursorY = targetY
                        cursorFilterReady = true
                    } else {
                        // Low-pass filter removes frame-to-frame landmark jitter.
                        filteredCursorX += (targetX - filteredCursorX) * 0.48f
                        filteredCursorY += (targetY - filteredCursorY) * 0.48f
                    }
                    if (cursorWasFist) {
                        val clicked = accessibility?.clickCursor() == true
                        showTrackingStatus(if (clicked) "Palm opened: click." else "Click unavailable: check Accessibility.")
                    } else {
                        showTrackingStatus("Open palm: cursor tracking.")
                    }
                    cursorWasFist = false
                    accessibility?.showCursor(true)
                    accessibility?.moveCursor(filteredCursorX, filteredCursorY)
                    lastFingerGesture = null
                    candidateFingerGesture = null
                    candidateFingerFrames = 0
                    neutralFingerFrames = 0
                    return
                }

                if (fist) {
                    if (cursorEnabled) {
                        accessibility?.showCursor(true)
                        cursorWasFist = true
                    } else {
                        accessibility?.showCursor(false)
                        cursorWasFist = false
                    }
                    candidateFingerGesture = null
                    candidateFingerFrames = 0
                    neutralFingerFrames = 0
                    lastFingerGesture = null
                    showTrackingStatus(if (cursorEnabled) "Fist: cursor held. Open palm to click." else "Cursor OFF: fist has no cursor action.")
                    return
                }

                // A single raised finger maps to one direction. Require a stable
                // classification across several frames to prevent random triggers.
                val direction = when {
                    indexUp && !middleUp && !ringUp && !littleUp -> "up"
                    !indexUp && !middleUp && !ringUp && littleUp -> "down"
                    !indexUp && middleUp && !ringUp && !littleUp -> "left"
                    !indexUp && !middleUp && ringUp && !littleUp -> "right"
                    else -> null
                }

                if (direction == null) {
                    neutralFingerFrames++
                    if (neutralFingerFrames >= 4) {
                        lastFingerGesture = null
                        candidateFingerGesture = null
                        candidateFingerFrames = 0
                    }
                    showTrackingStatus("Hold one finger clearly extended for a swipe.")
                    return
                }

                neutralFingerFrames = 0
                if (direction == candidateFingerGesture) {
                    candidateFingerFrames++
                } else {
                    candidateFingerGesture = direction
                    candidateFingerFrames = 1
                }

                accessibility?.showCursor(false)
                val currentTime = SystemClock.elapsedRealtime()
                if (candidateFingerFrames >= 4 &&
                    direction != lastFingerGesture &&
                    currentTime - lastGestureAt >= 650L) {
                    if (accessibility == null) {
                        showTrackingStatus("Hand detected, but Accessibility is disconnected.")
                    } else {
                        val accepted = accessibility.scroll(direction)
                        showTrackingStatus(if (accepted) "${direction.uppercase()} finger swipe." else "Android rejected the gesture.")
                    }
                    lastGestureAt = currentTime
                    lastFingerGesture = direction
                }
            } finally {
                mpImage.close()
                bitmap.recycle()
            }
        } catch (error: Exception) {
            showTrackingStatus("Frame error: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
        } finally {
            imageProxy.close()
        }
    }


    /** Face classification runs separately; a two-eye closure of 450 ms emits one key event. */
    private fun detectLongBlink(frame: Bitmap, rotationDegrees: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFaceDetectionAt < 110L || !faceDetectionInFlight.compareAndSet(false, true)) return
        lastFaceDetectionAt = now
        val snapshot = frame.copy(Bitmap.Config.ARGB_8888, false)
        val detector = faceDetector
        if (detector == null) { snapshot.recycle(); faceDetectionInFlight.set(false); return }
        detector.process(InputImage.fromBitmap(snapshot, rotationDegrees)).addOnCompleteListener(faceExecutor) { task ->
            try {
                if (task.isSuccessful) {
                    val face = task.result?.firstOrNull()
                    val left = face?.leftEyeOpenProbability
                    val right = face?.rightEyeOpenProbability
                    if (left != null && right != null) {
                        val time = SystemClock.elapsedRealtime()
                        if (left < 0.25f && right < 0.25f) {
                            if (eyesClosedSince == 0L) eyesClosedSince = time
                            if (!blinkLatched && time - eyesClosedSince >= 450L && time - lastBlinkAt >= 900L) {
                                blinkEvent.set(true); blinkLatched = true; lastBlinkAt = time
                            }
                        } else if (left > 0.65f && right > 0.65f) {
                            eyesClosedSince = 0L; blinkLatched = false
                        }
                    } else { eyesClosedSince = 0L; blinkLatched = false }
                }
            } finally { snapshot.recycle(); faceDetectionInFlight.set(false) }
        }
    }
    private fun isFingerExtended(
        wrist: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        tip: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        pip: com.google.mediapipe.tasks.components.containers.NormalizedLandmark
    ): Boolean {
        fun distance(a: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
                     b: com.google.mediapipe.tasks.components.containers.NormalizedLandmark): Float {
            val dx = a.x() - b.x()
            val dy = a.y() - b.y()
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }
        val tipDistance = distance(wrist, tip)
        val pipDistance = distance(wrist, pip)
        return tipDistance > pipDistance * 1.14f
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
        faceDetector?.close()
        faceDetector = null
        if (::faceExecutor.isInitialized) faceExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "air_control_x_tracking"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.aircontrolx.app.STOP_BACKGROUND_GESTURES"
    }
}

