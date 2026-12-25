package com.aircontrolx.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class GestureAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /**
     * Inject a real screen swipe. "up" means the user's requested content
     * scrolls upward, so the injected finger travels from bottom to top.
     */
    fun scroll(direction: String): Boolean {
        if (direction != "up" && direction != "down") return false

        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * 0.5f
        val top = metrics.heightPixels * 0.28f
        val bottom = metrics.heightPixels * 0.72f

        val startY = if (direction == "up") bottom else top
        val endY = if (direction == "up") top else bottom

        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 420)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        return dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    lastGestureCompleted = true
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    lastGestureCompleted = false
                }
            },
            null
        )
    }

    @Volatile
    var lastGestureCompleted: Boolean = false
        private set

    companion object {
        @Volatile var instance: GestureAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
