package com.aircontrolx.app

import android.inputmethodservice.InputMethodService
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout

/**
 * System-wide AIR CONTROL X keyboard.
 * This first foundation provides a native Android IME and reliable text entry.
 * Camera-driven air key selection is layered on after the IME lifecycle is verified.
 */
class AirKeyboardService : InputMethodService() {
    private var shifted = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            setBackgroundColor(Color.rgb(10, 16, 25))
        }

        val brand = Button(this).apply {
            text = "AIR CONTROL X  ·  AIR KEYBOARD"
            isAllCaps = false
            setTextColor(Color.rgb(120, 205, 255))
            textSize = 11f
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = false
        }
        root.addView(brand, LinearLayout.LayoutParams(-1, dp(30)))

        addRow(root, listOf("q","w","e","r","t","y","u","i","o","p"))
        addRow(root, listOf("a","s","d","f","g","h","j","k","l"), horizontalPadding = 14)
        addRow(root, listOf("⇧","z","x","c","v","b","n","m","⌫"), horizontalPadding = 2)
        addRow(root, listOf("?123",",","SPACE",".","↵"), horizontalPadding = 0, special = true)
        return root
    }

    private fun addRow(root: LinearLayout, keys: List<String>, horizontalPadding: Int = 0, special: Boolean = false) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val params = LinearLayout.LayoutParams(-1, dp(49)).apply {
            bottomMargin = dp(5)
            leftMargin = dp(horizontalPadding)
            rightMargin = dp(horizontalPadding)
        }
        root.addView(row, params)
        keys.forEach { key ->
            val button = Button(this).apply {
                text = when (key) { "SPACE" -> "English (US)"; else -> key }
                isAllCaps = false
                textSize = if (key.length > 1) 12f else 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (key in listOf("⇧","⌫","↵","?123")) Color.rgb(35, 63, 88) else Color.rgb(28, 38, 52))
                    setStroke(dp(1), Color.rgb(48, 65, 84))
                }
                setOnClickListener { handleKey(key) }
            }
            val weight = when (key) { "SPACE" -> 4f; "?123", "⇧", "⌫", "↵" -> 1.45f; else -> 1f }
            row.addView(button, LinearLayout.LayoutParams(0, -1, weight).apply {
                leftMargin = dp(2); rightMargin = dp(2)
            })
        }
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
            "?123" -> { /* Number layer is added with the air-selection phase. */ }
            else -> ic.commitText(if (shifted) key.uppercase() else key, 1)
        }
        if (shifted && key.length == 1) shifted = false
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}