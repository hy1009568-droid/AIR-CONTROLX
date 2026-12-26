package com.aircontrolx.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class GestureAccessibilityService : AccessibilityService() {
    private var windowManager: WindowManager? = null
    private var cursorView: CursorView? = null
    @Volatile private var cursorX = 0f
    @Volatile private var cursorY = 0f
    @Volatile private var cursorVisible = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cursorUpdatePending = AtomicBoolean(false)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    fun showCursor(show: Boolean) {
        if (show && cursorVisible) return
        if (!show && !cursorVisible && cursorView == null) return
        runOnUiThreadCompat {
            if (show) {
                if (cursorView == null) {
                    val view = CursorView()
                    val params = WindowManager.LayoutParams(
                        38, 38,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.START
                        x = (cursorX - 19f).roundToInt()
                        y = (cursorY - 19f).roundToInt()
                    }
                    try {
                        windowManager?.addView(view, params)
                        cursorView = view
                    } catch (_: Exception) {
                        cursorView = null
                    }
                }
                cursorVisible = cursorView != null
            } else {
                cursorView?.let { view ->
                    try { windowManager?.removeView(view) } catch (_: Exception) { }
                }
                cursorView = null
                cursorVisible = false
            }
        }
    }

    fun moveCursor(normalizedX: Float, normalizedY: Float) {
        val metrics = resources.displayMetrics
        cursorX = normalizedX.coerceIn(0.03f, 0.97f) * metrics.widthPixels
        cursorY = normalizedY.coerceIn(0.04f, 0.96f) * metrics.heightPixels
        // Coalesce camera-frame updates: never queue a long backlog on the UI thread.
        if (cursorUpdatePending.compareAndSet(false, true)) {
            mainHandler.post {
                Choreographer.getInstance().postFrameCallback {
                    cursorUpdatePending.set(false)
                    val view = cursorView ?: return@postFrameCallback
                    val params = view.layoutParams as? WindowManager.LayoutParams ?: return@postFrameCallback
                    params.x = (cursorX - 19f).roundToInt()
                    params.y = (cursorY - 19f).roundToInt()
                    try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) { }
                }
            }
        }
    }

    fun clickCursor(): Boolean {
        if (!cursorVisible) return false
        val path = Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX + 1f, cursorY + 1f)
        }
        val tap = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
            .build()
        return dispatchGesture(tap, null, null)
    }

    fun scroll(direction: String): Boolean {
        if (direction !in setOf("up", "down", "left", "right")) return false
        val metrics = resources.displayMetrics
        val centerX = metrics.widthPixels * 0.5f
        val centerY = metrics.heightPixels * 0.5f
        val insetX = metrics.widthPixels * 0.28f
        val insetY = metrics.heightPixels * 0.28f
        val startX = when (direction) { "left" -> metrics.widthPixels - insetX; "right" -> insetX; else -> centerX }
        val endX = when (direction) { "left" -> insetX; "right" -> metrics.widthPixels - insetX; else -> centerX }
        val startY = when (direction) { "up" -> metrics.heightPixels - insetY; "down" -> insetY; else -> centerY }
        val endY = when (direction) { "up" -> insetY; "down" -> metrics.heightPixels - insetY; else -> centerY }
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 420)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private inline fun runOnUiThreadCompat(crossinline action: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { action() }
    }

    private inner class CursorView : View(this@GestureAccessibilityService) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0, 230, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawCircle(width / 2f, height / 2f, 13f, ring)
            canvas.drawCircle(width / 2f, height / 2f, 3.5f, dot)
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        showCursor(false)
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: GestureAccessibilityService? = null
            private set
    }
}
