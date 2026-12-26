package com.aircontrolx.app

/**
 * In-process bridge between the camera analyzer and the currently visible system IME.
 * It is deliberately inactive unless the user enables Air Mode in the keyboard.
 */
object AirTypingController {
    @Volatile var airModeEnabled: Boolean = false
    @Volatile private var pointerListener: ((Float, Float) -> Unit)? = null

    fun attach(listener: (Float, Float) -> Unit) {
        pointerListener = listener
    }

    fun detach() {
        pointerListener = null
        airModeEnabled = false
    }

    fun isListening(): Boolean = pointerListener != null

    fun publish(indexX: Float, indexY: Float) {
        pointerListener?.invoke(indexX, indexY)
    }
}
