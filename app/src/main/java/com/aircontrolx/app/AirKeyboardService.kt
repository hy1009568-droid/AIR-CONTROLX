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
    private var keyboardRowsContainer: LinearLayout? = null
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
        addEmojiPanel(root)
        val keyboardRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        keyboardRowsContainer = keyboardRows
        root.addView(keyboardRows, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (!numbersMode) {
            addRow(keyboardRows, listOf("q","w","e","r","t","y","u","i","o","p"))
            addRow(keyboardRows, listOf("a","s","d","f","g","h","j","k","l"), horizontalPadding = 14)
            addRow(keyboardRows, listOf("⇧","z","x","c","v","b","n","m","⌫"), horizontalPadding = 2)
            addRow(keyboardRows, listOf("?123","☺",",","SPACE",".","↵"))
        } else {
            addRow(keyboardRows, listOf("1","2","3","4","5","6","7","8","9","0"))
            addRow(keyboardRows, listOf("@","#","$","%","&","-","+","(",")","/"))
            addRow(keyboardRows, listOf("=","*","\"","'",":",";","!","?","⌫"), horizontalPadding = 2)
            addRow(keyboardRows, listOf("ABC","☺",",","SPACE",".","↵"))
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
            val weight = when (key) { "SPACE" -> 4f; "?123", "ABC", "⇧", "⌫", "↵", "☺" -> 1.45f; else -> 1f }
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
        val abcRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val abcButton = Button(this).apply {
            text = "ABC"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            background = keyBackground(Color.rgb(35, 63, 88))
            setOnClickListener { setEmojiPanelVisible(false) }
        }
        abcRow.addView(abcButton, LinearLayout.LayoutParams(-1, dp(38)))
        panel.addView(abcRow, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(3) })
        root.addView(panel, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(3)
        })
    }

    private fun setEmojiPanelVisible(visible: Boolean) {
        emojiPanelVisible = visible
        emojiPanel?.visibility = if (visible) View.VISIBLE else View.GONE
        keyboardRowsContainer?.visibility = if (visible) View.GONE else View.VISIBLE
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
        val value = message.trim().lowercase()
        fun has(vararg words: String) = words.any { value.contains(it) }
        val variants = when {
            has("thank you", "thanks", "thank u", "thx", "shukriya", "dhanyawad") -> listOf(
                listOf("Arey, koi baat nahi! 😊", "Kabhi bhi, happy to help 😄", "You're welcome! Happy to help."),
                listOf("Isme thanks ki kya baat! 😄", "No worries, anytime!", "No problem at all!"),
                listOf("Mention mat karo 😊", "Always, bata dena agar kuch chahiye.", "Glad I could help!")
            )
            has("sorry", "my bad", "apologies", "maaf", "galti") -> listOf(
                listOf("Koi baat nahi, chill karo 😊", "It's okay, hota hai.", "No worries, it's alright."),
                listOf("Arey koi issue nahi!", "Chhodo, all good 😄", "It's completely fine."),
                listOf("Sab theek hai, tension mat lo.", "No problem, we're good.", "That's alright, don't worry.")
            )
            Regex("^(hi|hii+|hello|hey|heyy+|namaste|hola)(\\b|\\s|[!.])").containsMatchIn(value) -> listOf(
                listOf("Heyy! Kya haal hai? 😊", "Hii! Kya chal raha hai?", "Hey! How are you doing?"),
                listOf("Arey hello! Sab badhiya?", "Heyy, bolo kya scene hai 😄", "Hi! What's up?"),
                listOf("Hii! Kaise ho?", "Hello! Batao, kya chal raha?", "Hey there! How's it going?")
            )
            has("how are you", "how r u", "how're you", "kaise ho", "kaisi ho", "kya haal", "sab badhiya") -> listOf(
                listOf("Main badhiya! Tum batao 😊", "Sab mast, tum kaise ho?", "I'm doing well, how about you?"),
                listOf("All good yahan! Tum sunao 😄", "Badhiya, aaj tumhara din kaisa hai?", "Doing great! How are things with you?"),
                listOf("Mast! Tumhara kya haal hai?", "I'm good, thanks for asking!", "Pretty good! And you?")
            )
            has("where are you", "kahan ho", "kidhar ho", "reached", "pahunch") -> listOf(
                listOf("Abhi yahin hoon, tum kahan ho?", "Bas aa raha/rahi hoon, thoda time lagega.", "I'm nearby; where are you?"),
                listOf("Location bhej do, main check karta/karti hoon.", "Thodi der mein pahunchta/pahunchti hoon.", "Where are you right now?"),
                listOf("Abhi raste mein hoon, update deta/deti hoon.", "Tum apni location share kar do.", "I'm on my way; I'll update you.")
            )
            has("call me", "phone kar", "call kar", "ring me") -> listOf(
                listOf("Haan, thodi der mein call karta/karti hoon.", "Abhi busy hoon, free hoke call karun?", "Sure, I'll call you in a bit."),
                listOf("Okay, 5 minute mein call karta/karti hoon.", "Abhi baat kar sakte hain kya?", "Can I call you shortly?"),
                listOf("Haan, call karunga/karungi.", "Tum call kar lo, main pick karta/karti hoon.", "I'll give you a call soon.")
            )
            has("meet", "hangout", "plan", "coming", "aana", "milte", "kab free", "free ho") -> listOf(
                listOf("Haan bilkul! Kab aur kahan milna hai? 😊", "Sounds good, time bata dena.", "I'm in! What time works for you?"),
                listOf("Done! Place decide kar lo 😄", "Haan, mera plan ban sakta hai.", "That works for me. Let's decide a time."),
                listOf("Chalo, plan fix karte hain!", "Main check karke confirm karta/karti hoon.", "Sure, let's make a plan.")
            )
            has("love this", "nice pic", "looking good", "awesome", "amazing", "mast hai", "badhiya", "sahi lag") -> listOf(
                listOf("Thank youu! 😊", "Arey thanks, achha laga sunke!", "Thank you! That means a lot."),
                listOf("Shukriya! 😄", "Haha thanks yaar!", "Thanks, glad you liked it!"),
                listOf("Aww, thank you!", "Thanks! Tumhe pasand aaya, bas 😄", "Really appreciate that!")
            )
            has("miss you", "yaad aa", "long time") -> listOf(
                listOf("Arey, kaafi time ho gaya! Kya haal hai? 😊", "Haan yaar, kab mil rahe hain?", "It's been a while! How have you been?"),
                listOf("Sach mein, bahut din ho gaye 😄", "Chalo jaldi catch up karte hain.", "We should catch up soon!"),
                listOf("Tum sunao, sab kaisa chal raha?", "Haan, baat karte hain jaldi.", "I've missed catching up with you!")
            )
            value.endsWith("?") || Regex("^(what|why|when|where|who|how|can|could|would|will|do|does|did|is|are|am|should)\\b").containsMatchIn(value) -> listOf(
                listOf("Achha question hai, ek sec sochne do 😅", "Mere hisaab se haan, but confirm kar leta/leti hoon.", "Good question. Let me think about it."),
                listOf("Haan, possible hai! Tum kya sochte ho?", "Pakka nahi, check karke batata/batati hoon.", "I'm not completely sure yet; let me check."),
                listOf("Iske baare mein thoda aur batao?", "Depends karta hai, context kya hai?", "Could you share a little more context?")
            )
            has("good night", "gn", "shubh ratri") -> listOf(
                listOf("Good night! Achhe se sona 😊", "Shubh ratri, kal baat karte hain.", "Good night! Sleep well."),
                listOf("Night night! Take care 😄", "Tum bhi rest karo, good night!", "Have a peaceful night!"),
                listOf("Kal milte hain, good night.", "Sweet dreams!", "Good night, talk tomorrow.")
            )
            has("good morning", "gm", "suprabhat") -> listOf(
                listOf("Good morning! Aaj ka din mast ho 😊", "Morning! Kya haal hai?", "Good morning! Hope you have a great day."),
                listOf("Utho ji, good morning 😄", "Morning! Aaj kya plans hain?", "Morning! How's your day starting?"),
                listOf("Good morning! Sab badhiya?", "Have a great day ahead!", "Wishing you a lovely morning!")
            )
            else -> {
                val excerpt = message.trim().replace(Regex("\\s+"), " ").take(42)
                listOf(
                    listOf("Achha, samajh gaya/gayi. $excerpt", "Ohh achha! Iske baare mein aur batao 😊", "I see what you mean. Tell me more."),
                    listOf("Haan, got it! Aage kya hua?", "Achhaaa, phir? 😄", "Got it. What happened next?"),
                    listOf("Hmm, samajh aaya. Tum kya sochte ho?", "Achha, ye toh interesting hai!", "That's interesting. What do you think?")
                )
            }
        }
        return variants[cycle.coerceIn(0, 2)]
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
            "☺" -> setEmojiPanelVisible(!emojiPanelVisible)
            "?123", "ABC" -> { numbersMode = !numbersMode; setInputView(onCreateInputView()) }
            else -> {
                ic.commitText(if (shifted) key.uppercase() else key, 1)
                if (shifted) shifted = false
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
