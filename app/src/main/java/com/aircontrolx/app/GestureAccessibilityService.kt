package com.aircontrolx.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class GestureAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    fun scroll(direction: String): Boolean {
        if (direction != "up" && direction != "down") return false
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * 0.5f
        val startY: Float
        val endY: Float
        if (direction == "down") {
            startY = metrics.heightPixels * 0.72f
            endY = metrics.heightPixels * 0.30f
        } else {
            startY = metrics.heightPixels * 0.30f
            endY = metrics.heightPixels * 0.72f
        }
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    companion object {
        @Volatile var instance: GestureAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
