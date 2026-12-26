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
import android.content.Intent
import android.provider.Settings

/**
 * System-wide AIR CONTROL X keyboard with touch entry and optional camera-driven
 * index-finger pointing + steady-key dwell selection.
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
        addSmartReplyRow(root)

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
        AirTypingController.attach { x, y, _ -> onAirPointer(x, y) }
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
        button.text = if (AirTypingController.airModeEnabled) "AIR MODE ON  ·  INDEX HOLD TO TYPE" else "ENABLE AIR MODE"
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

    private fun addSmartReplyRow(root: LinearLayout) {
        val prefs = getSharedPreferences("air_smart_reply", MODE_PRIVATE)
        val message = prefs.getString("latest_message", null)
        val timestamp = prefs.getLong("latest_time", 0L)
        val fresh = !message.isNullOrBlank() && System.currentTimeMillis() - timestamp < 24L * 60L * 60L * 1000L

        val title = TextView(this).apply {
            text = if (fresh) "SMART REPLY  ·  ${prefs.getString("latest_sender", "Instagram")}" else "SMART REPLY  ·  ENABLE NOTIFICATION ACCESS"
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(120, 205, 255))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { }
            }
        }
        root.addView(title, LinearLayout.LayoutParams(-1, dp(24)))

        if (fresh) {
            val suggestions = buildLocalSuggestions(message!!)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            root.addView(row, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(4) })
            suggestions.forEachIndexed { index, suggestion ->
                val chip = Button(this).apply {
                    text = suggestion
                    isAllCaps = false
                    textSize = 9f
                    minHeight = 0
                    minWidth = 0
                    setPadding(dp(3), 0, dp(3), 0)
                    setTextColor(Color.WHITE)
                    background = keyBackground(Color.rgb(35, 63, 88))
                    setOnClickListener { currentInputConnection?.commitText(suggestion, 1) }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    leftMargin = dp(2); rightMargin = dp(2)
                })
            }
        }
    }

    private fun buildLocalSuggestions(message: String): List<String> {
        val value = message.lowercase()
        return when {
            listOf("thank", "thanks", "thx").any { value.contains(it) } ->
                listOf("You're welcome!", "Koi baat nahi 😄", "Anytime!")
            listOf("hi", "hello", "hey").any { value.startsWith(it) } ->
                listOf("Hey! Kya haal hai?", "Hey, what's up?", "Hii! How are you?")
            listOf("meet", "coming", "plan", "when", "time").any { value.contains(it) } ->
                listOf("Haan, sure! Time bata dena.", "Sounds good! What time?", "Plan sounds nice 😄")
            value.contains("?") ->
                listOf("Haan, bilkul!", "I think so, yes.", "Ek sec, confirm karke batata hoon.")
            else ->
                listOf("Haan, samajh gaya.", "Okay, sounds good!", "Achha, tell me more.")
        }
    }

    private fun onAirPointer(cameraX: Float, cameraY: Float) {
        mainHandler.post {
            if (!AirTypingController.airModeEnabled) {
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
            val special = key in listOf("⇧","⌫","↵","?123","ABC")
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
