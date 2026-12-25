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

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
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
