package com.aircontrolx.app

import android.inputmethodservice.InputMethodService
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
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
    private var smartReplyContainer: LinearLayout? = null
    private var smartReplySignature: String? = null
    private var smartReplyCycle = 0
    private var smartReplyPolling = false
    private var emojiPanel: LinearLayout? = null
    private var emojiPanelVisible = false
    private var pendingPointerX = 0f
    private var pendingPointerY = 0f
    private var pointerUpdatePosted = false
    private var backspaceHeld = false
    private val backspaceRepeat = object : Runnable {
        override fun run() {
            if (!backspaceHeld) return
            currentInputConnection?.deleteSurroundingText(1, 0)
            mainHandler.postDelayed(this, 55L)
        }
    }
    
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
        smartReplyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(smartReplyContainer, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        refreshSmartReplyRow()
        val emojiToggle = Button(this).apply {
            text = "☺  EMOJI"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = keyBackground(Color.rgb(35, 63, 88))
            setOnClickListener {
                emojiPanelVisible = !emojiPanelVisible
                emojiPanel?.visibility = if (emojiPanelVisible) View.VISIBLE else View.GONE
                text = if (emojiPanelVisible) "✕  CLOSE EMOJI" else "☺  EMOJI"
            }
        }
        root.addView(emojiToggle, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(3) })
        addEmojiPanel(root)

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
        startSmartReplyPolling()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopSmartReplyPolling()
        AirTypingController.detach()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        backspaceHeld = false
        mainHandler.removeCallbacks(backspaceRepeat)
        stopSmartReplyPolling()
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
                if (key == "⌫") {
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                backspaceHeld = true
                                flashKey("⌫")
                                currentInputConnection?.deleteSurroundingText(1, 0)
                                mainHandler.removeCallbacks(backspaceRepeat)
                                mainHandler.postDelayed(backspaceRepeat, 380L)
                                true
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                backspaceHeld = false
                                mainHandler.removeCallbacks(backspaceRepeat)
                                view.performClick()
                                true
                            }
                            else -> true
                        }
                    }
                } else {
                    setOnClickListener { handleKey(key) }
                }
            }
            keyButtons[key] = button
            val weight = when (key) { "SPACE" -> 4f; "?123", "ABC", "⇧", "⌫", "↵" -> 1.45f; else -> 1f }
            row.addView(button, LinearLayout.LayoutParams(0, -1, weight).apply {
                leftMargin = dp(2); rightMargin = dp(2)
            })
        }
    }

    private fun startSmartReplyPolling() {
        if (smartReplyPolling) return
        smartReplyPolling = true
        mainHandler.post(smartReplyRefreshRunnable)
    }

    private fun stopSmartReplyPolling() {
        smartReplyPolling = false
        mainHandler.removeCallbacks(smartReplyRefreshRunnable)
    }

    private val smartReplyRefreshRunnable = object : Runnable {
        override fun run() {
            if (!smartReplyPolling) return
            refreshSmartReplyRow()
            mainHandler.postDelayed(this, 450L)
        }
    }

    private fun refreshSmartReplyRow() {
        val container = smartReplyContainer ?: return
        val prefs = getSharedPreferences("air_smart_reply", MODE_PRIVATE)
        val message = prefs.getString("latest_message", null)
        val timestamp = prefs.getLong("latest_time", 0L)
        val sender = prefs.getString("latest_sender", "Instagram").orEmpty()
        val fresh = !message.isNullOrBlank() && System.currentTimeMillis() - timestamp < 24L * 60L * 60L * 1000L
        val signature = if (fresh) "$timestamp|$sender|$message" else "empty"
        if (signature == smartReplySignature) return
        smartReplySignature = signature
        container.removeAllViews()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = if (fresh) "SMART REPLY  ·  $sender" else "SMART REPLY  ·  WAITING FOR INSTAGRAM MESSAGE"
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(120, 205, 255))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(22), 1f))
        if (fresh) {
            val more = Button(this).apply {
                text = "↻ MORE"
                isAllCaps = false
                textSize = 9f
                minHeight = 0
                minWidth = 0
                setPadding(dp(5), 0, dp(5), 0)
                setTextColor(Color.WHITE)
                background = keyBackground(Color.rgb(35, 63, 88))
                setOnClickListener {
                    smartReplyCycle = (smartReplyCycle + 1) % 3
                    smartReplySignature = null
                    refreshSmartReplyRow()
                }
            }
            header.addView(more, LinearLayout.LayoutParams(dp(68), dp(25)))
        } else {
            title.setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { }
            }
        }
        container.addView(header, LinearLayout.LayoutParams(-1, dp(25)))

        if (fresh) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            container.addView(row, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(3) })
            buildLocalSuggestions(message!!, smartReplyCycle).forEach { suggestion ->
                val chip = Button(this).apply {
                    text = suggestion
                    isAllCaps = false
                    textSize = 9f
                    minHeight = 0
                    minWidth = 0
                    setPadding(dp(3), 0, dp(3), 0)
                    setTextColor(Color.WHITE)
                    background = keyBackground(Color.rgb(35, 63, 88))
                    setOnClickListener {
                        currentInputConnection?.commitText(suggestion, 1)
                        flashButton(this)
                    }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    leftMargin = dp(2); rightMargin = dp(2)
                })
            }
        }
    }

    private fun addEmojiPanel(root: LinearLayout) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (emojiPanelVisible) View.VISIBLE else View.GONE
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = keyBackground(Color.rgb(16, 25, 37))
        }
        emojiPanel = panel
        val groups = listOf(
            listOf("😀","😃","😄","😁","😆","😅","😂","🤣"),
            listOf("😊","😇","🙂","🙃","😉","😍","🥰","😘"),
            listOf("😎","🤔","😭","🥺","😡","😴","🤯","🫡"),
            listOf("❤️","🧡","💛","💚","💙","💜","✨","🔥"),
            listOf("👍","👎","🙏","👏","🤝","💯","🎉","🤍")
        )
        groups.forEach { emojis ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            panel.addView(row, LinearLayout.LayoutParams(-1, dp(34)).apply { bottomMargin = dp(2) })
            emojis.forEach { emoji ->
                val key = Button(this).apply {
                    text = emoji
                    textSize = 18f
                    minHeight = 0
                    minWidth = 0
                    setPadding(0, 0, 0, 0)
                    stateListAnimator = null
                    setTextColor(Color.WHITE)
                    background = keyBackground(Color.rgb(28, 38, 52))
                    setOnClickListener {
                        flashButton(this)
                        currentInputConnection?.commitText(emoji, 1)
                    }
                }
                row.addView(key, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    leftMargin = dp(1); rightMargin = dp(1)
                })
            }
        }
        root.addView(panel, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(3)
        })
    }

    private fun flashButton(button: Button) {
        val original = button.background
        button.background = keyBackground(Color.rgb(105, 220, 255))
        mainHandler.postDelayed({
            if (button.parent != null) button.background = original
        }, 150L)
    }

    private fun flashKey(key: String) {
        val button = keyButtons[key] ?: return
        button.background = keyBackground(Color.WHITE)
        mainHandler.postDelayed({
            if (button.parent != null) {
                val selected = selectedKey == key && AirTypingController.airModeEnabled
                val special = key in listOf("⇧","⌫","↵","?123","ABC")
                button.background = keyBackground(
                    if (selected) Color.rgb(0, 145, 170)
                    else if (special) Color.rgb(35, 63, 88)
                    else Color.rgb(28, 38, 52)
                )
            }
        }, 150L)
    }

    private fun buildLocalSuggestions(message: String, cycle: Int = 0): List<String> {
        val value = message.lowercase()
        val sets = when {
            listOf("thank", "thanks", "thx").any { value.contains(it) } -> listOf(
                listOf("You're welcome!", "Koi baat nahi 😄", "Anytime!"),
                listOf("No worries!", "Arey it's okay 😄", "Mention not!"),
                listOf("Always!", "Khushi hui help karke.", "No problem at all!")
            )
            listOf("hi", "hello", "hey").any { value.startsWith(it) } -> listOf(
                listOf("Hey! Kya haal hai?", "Hey, what's up?", "Hii! How are you?"),
                listOf("Hii! Kya chal raha?", "Hello! How's your day?", "Heyy 😄"),
                listOf("Hey! Long time!", "All good? You tell.", "Hii, bolo!")
            )
            listOf("meet", "coming", "plan", "when", "time").any { value.contains(it) } -> listOf(
                listOf("Haan, sure! Time bata dena.", "Sounds good! What time?", "Plan sounds nice 😄"),
                listOf("I'm in!", "Haan bilkul, kab?", "Let's plan it."),
                listOf("Works for me.", "Haan, details bhej do.", "Sure, place bhi bata dena.")
            )
            value.contains("?") -> listOf(
                listOf("Haan, bilkul!", "I think so, yes.", "Ek sec, confirm karke batata hoon."),
                listOf("Good question 😅", "Maybe, let me check.", "Haan, mostly."),
                listOf("Not sure yet.", "I'll let you know.", "Kya tumhe kya lagta hai?")
            )
            else -> listOf(
                listOf("Haan, samajh gaya.", "Okay, sounds good!", "Achha, tell me more."),
                listOf("Achhaaa 😄", "Ohh, got it.", "Phir kya hua?"),
                listOf("That's interesting!", "Haan, sahi hai.", "I get your point.")
            )
        }
        return sets[cycle.coerceIn(0, 2)]
    }

    private fun onAirPointer(cameraX: Float, cameraY: Float) {
        pendingPointerX = cameraX
        pendingPointerY = cameraY
        if (pointerUpdatePosted) return
        pointerUpdatePosted = true
        mainHandler.post {
            pointerUpdatePosted = false
            val cameraX = pendingPointerX
            val cameraY = pendingPointerY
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
        flashKey(key)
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
