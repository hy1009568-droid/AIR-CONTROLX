package com.aircontrolx.app

import android.inputmethodservice.InputMethodService
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * System-wide AIR CONTROL X keyboard with touch entry and optional camera-driven
 * index-finger pointing + long-blink selection.
 */
class AirKeyboardService : InputMethodService() {
    private var shifted = false
    private var numbersMode = false
    private var selectedSince = 0L
    private var committedForCurrentKey = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
    private var statusView: TextView? = null
    private val keyButtons = linkedMapOf<String, Button>()
    private var selectedKey: String? = null
    
    override fun onCreateInputView(): View {
        keyButtons.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(7), dp(6), dp(7))
            setBackgroundColor(Color.rgb(10, 16, 25))
        }
        rootView = root

        val header = TextView(this).apply {
            text = "AIR CONTROL X  ·  AIR KEYBOARD"
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(120, 205, 255))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(header, LinearLayout.LayoutParams(-1, dp(24)))

        val airMode = Button(this).apply {
            text = if (AirTypingController.airModeEnabled) "AIR MODE ON  ·  HOLD ON KEY TO TYPE" else "ENABLE AIR MODE"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            background = keyBackground(if (AirTypingController.airModeEnabled) Color.rgb(0, 115, 130) else Color.rgb(35, 63, 88))
            setOnClickListener {
                AirTypingController.airModeEnabled = !AirTypingController.airModeEnabled
                blinkWasDown = false
                updateAirModeLabel(this)
                statusView?.text = if (AirTypingController.airModeEnabled)
                    "Point with index finger; hold index finger steady on a key for 0.3s to type."
                else "Touch keyboard ready."
            }
        }
        root.addView(airMode, LinearLayout.LayoutParams(-1, dp(35)).apply { bottomMargin = dp(4) })

        statusView = TextView(this).apply {
            text = if (AirTypingController.airModeEnabled) "Point at a key and hold steady for 0.3s to type." else "Touch keyboard ready."
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(160, 180, 200))
            textSize = 10f
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, dp(20)))

        if (!numbersMode) {
            addRow(root, listOf("q","w","e","r","t","y","u","i","o","p"))
            addRow(root, listOf("a","s","d","f","g","h","j","k","l"), horizontalPadding = 14)
            addRow(root, listOf("⇧","z","x","c","v","b","n","m","⌫"), horizontalPadding = 2)
            addRow(root, listOf("?123",",","SPACE",".","↵"))
        } else {
            addRow(root, listOf("1","2","3","4","5","6","7","8","9","0"))
            addRow(root, listOf("@","#","$","%","&","-","+","(",")","/"))
            addRow(root, listOf("=","*","\"","'",":",";","!","?","⌫"), horizontalPadding = 2)
            addRow(root, listOf("ABC",",","SPACE",".","↵"))
        }
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        AirTypingController.attach { x, y -> onAirPointer(x, y) }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        AirTypingController.detach()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        AirTypingController.detach()
        super.onDestroy()
    }

    private fun updateAirModeLabel(button: Button) {
        button.text = if (AirTypingController.airModeEnabled) "AIR MODE ON  ·  LONG BLINK TO TYPE" else "ENABLE AIR MODE"
        button.background = keyBackground(if (AirTypingController.airModeEnabled) Color.rgb(0, 115, 130) else Color.rgb(35, 63, 88))
    }

    private fun addRow(root: LinearLayout, keys: List<String>, horizontalPadding: Int = 0) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        root.addView(row, LinearLayout.LayoutParams(-1, dp(50)).apply {
            bottomMargin = dp(4)
            leftMargin = dp(horizontalPadding)
            rightMargin = dp(horizontalPadding)
        })
        keys.forEach { key ->
            val button = Button(this).apply {
                text = when (key) { "SPACE" -> "English (US)"; else -> key }
                isAllCaps = false
                textSize = if (key.length > 1) 11f else 18f
                minHeight = 0
                minWidth = 0
                setPadding(dp(1), 0, dp(1), 0)
                stateListAnimator = null
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = keyBackground(if (key in listOf("⇧","⌫","↵","?123","ABC")) Color.rgb(35, 63, 88) else Color.rgb(28, 38, 52))
                setOnClickListener { handleKey(key) }
            }
            keyButtons[key] = button
            val weight = when (key) { "SPACE" -> 4f; "?123", "ABC", "⇧", "⌫", "↵" -> 1.45f; else -> 1f }
            row.addView(button, LinearLayout.LayoutParams(0, -1, weight).apply {
                leftMargin = dp(2); rightMargin = dp(2)
            })
        }
    }

    private fun onAirPointer(cameraX: Float, cameraY: Float) {
        mainHandler.post {
            if (!AirTypingController.airModeEnabled) {
                blinkWasDown = false
                clearSelection()
                return@post
            }
            val root = rootView ?: return@post
            if (root.width <= 0 || root.height <= 0) return@post

            // Camera feed is rotated 90 degrees relative to the portrait keyboard.
            val localX = (1f - cameraY) * root.width
            val localY = (1f - cameraX) * root.height
            val rootLocation = IntArray(2)
            root.getLocationOnScreen(rootLocation)
            val screenX = rootLocation[0] + localX.toInt()
            val screenY = rootLocation[1] + localY.toInt()

            val hit = keyButtons.entries.firstOrNull { (_, button) ->
                if (button.width <= 0 || button.height <= 0) false else {
                    val location = IntArray(2)
                    button.getLocationOnScreen(location)
                    screenX >= location[0] && screenX <= location[0] + button.width &&
                        screenY >= location[1] && screenY <= location[1] + button.height
                }
            }?.key

            if (hit != selectedKey) {
                clearSelection()
                selectedKey = hit
                selectedSince = SystemClock.elapsedRealtime()
                committedForCurrentKey = false
                hit?.let { keyButtons[it]?.background = keyBackground(Color.rgb(0, 145, 170)) }
                statusView?.text = hit?.let { "Selected: $it · hold 0.3s" }
                    ?: "Move index finger over a key."
            }
            if (selectedKey != null && !committedForCurrentKey &&
                SystemClock.elapsedRealtime() - selectedSince >= 300L) {
                val keyToCommit = selectedKey!!
                handleKey(keyToCommit)
                committedForCurrentKey = true
                statusView?.text = "Typed: $keyToCommit · move to next key"
            }
        }
    }

    private fun clearSelection() {
        selectedKey?.let { key ->
            val special = key in listOf("⇧","⌫","↵","?123")
            keyButtons[key]?.background = keyBackground(
                if (special) Color.rgb(35, 63, 88) else Color.rgb(28, 38, 52)
            )
        }
        selectedKey = null
        selectedSince = 0L
        committedForCurrentKey = false
    }

    private fun keyBackground(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
        setStroke(dp(1), Color.rgb(48, 65, 84))
    }

    private fun handleKey(key: String) {
        val ic = currentInputConnection ?: return
        when (key) {
            "⇧" -> { shifted = !shifted; setInputView(onCreateInputView()) }
            "⌫" -> ic.deleteSurroundingText(1, 0)
            "SPACE" -> ic.commitText(" ", 1)
            "↵" -> {
                val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
                if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) ic.performEditorAction(action)
                else ic.commitText("\n", 1)
            }
            "?123", "ABC" -> { numbersMode = !numbersMode; setInputView(onCreateInputView()) }
            else -> {
                ic.commitText(if (shifted) key.uppercase() else key, 1)
                if (shifted) shifted = false
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
