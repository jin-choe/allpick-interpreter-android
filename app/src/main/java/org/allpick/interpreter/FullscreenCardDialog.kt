package org.allpick.interpreter

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Giant Fullscreen Show-to-Partner Card (for noisy restaurants, taxis, airports, hospitals).
 * Keeps screen awake while open and provides Normal (1.0x) and Slow (0.7x) TTS playback.
 */
object FullscreenCardDialog {
    fun show(
        activity: Activity,
        langLabel: String,
        translatedText: String,
        pronunciation: String = "",
        originalText: String = "",
        onSpeakNormal: () -> Unit,
        onSpeakSlow: () -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(22), dp(22), dp(16))
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val langTv = TextView(activity).apply {
            text = langLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(99).toFloat()
            }
        }
        root.addView(langTv)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(260)
            ).apply { topMargin = dp(18); bottomMargin = dp(16) }
        }
        val textBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
        scroll.addView(textBox)

        val mainTv = TextView(activity).apply {
            text = translatedText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.2f)
        }
        textBox.addView(mainTv)

        if (pronunciation.isNotBlank()) {
            val pronTv = TextView(activity).apply {
                text = pronunciation
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTextColor(Color.parseColor("#93C5FD"))
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, 0)
            }
            textBox.addView(pronTv)
        }

        if (originalText.isNotBlank()) {
            val origTv = TextView(activity).apply {
                text = originalText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, 0)
            }
            textBox.addView(origTv)
        }

        root.addView(scroll)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val btnNormal = MaterialButton(activity).apply {
            text = "🔊 ${activity.getString(R.string.btn_speak_normal)}"
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2563EB"))
            cornerRadius = dp(12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onSpeakNormal() }
        }
        val btnSlow = MaterialButton(activity).apply {
            text = "🐢 ${activity.getString(R.string.btn_speak_slow)}"
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#059669"))
            cornerRadius = dp(12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { onSpeakSlow() }
        }
        btnRow.addView(btnNormal)
        btnRow.addView(btnSlow)
        root.addView(btnRow)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(root)
            .setPositiveButton(R.string.btn_close, null)
            .create()

        dialog.setOnShowListener {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        dialog.show()
    }
}
