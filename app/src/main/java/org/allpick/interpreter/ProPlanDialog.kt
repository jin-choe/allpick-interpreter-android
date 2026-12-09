package org.allpick.interpreter

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object ProPlanDialog {
    fun show(activity: Activity) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val ent = InterpreterBillingManager.getEntitlements(activity)

        val scroll = ScrollView(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        scroll.addView(root)

        val subtitle = TextView(activity).apply {
            text = activity.getString(R.string.pro_dialog_subtitle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(subtitle)

        if (ent.isAdFree) {
            val activeBadge = TextView(activity).apply {
                text = if (ent.aiPro) {
                    activity.getString(R.string.pro_status_ai_active)
                } else {
                    activity.getString(R.string.pro_status_lifetime_active)
                }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#047857"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#ECFDF5"))
                    setStroke(dp(1), Color.parseColor("#10B981"))
                    cornerRadius = dp(12).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            root.addView(activeBadge)
        }

        // Card 1: Tier 2 - Lifetime Ad-Free (₩9,900 one-time)
        val lifetimeCard = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_lifetime_title),
            badge = activity.getString(R.string.plan_lifetime_badge),
            badgeColor = "#0F766E",
            price = InterpreterBillingManager.getLifetimePriceLabel(activity),
            desc = activity.getString(R.string.plan_lifetime_desc),
            highlighted = false,
            dp = ::dp
        )
        root.addView(lifetimeCard)

        // Card 2: Tier 3 - Premium AI Online (₩9,900/mo)
        val aiCard = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_ai_title),
            badge = activity.getString(R.string.plan_ai_badge),
            badgeColor = "#2563EB",
            price = InterpreterBillingManager.getAiMonthlyPriceLabel(activity),
            desc = activity.getString(R.string.plan_ai_desc),
            highlighted = true,
            dp = ::dp
        )
        root.addView(aiCard)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.pro_dialog_title))
            .setView(scroll)
            .setNeutralButton(activity.getString(R.string.btn_restore_purchases)) { _, _ ->
                InterpreterBillingManager.refreshPurchases { updated ->
                    val msg = if (updated.isAdFree) {
                        activity.getString(R.string.restore_success)
                    } else {
                        activity.getString(R.string.restore_empty)
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(activity.getString(R.string.btn_share_app)) { _, _ ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, activity.getString(R.string.share_app_body))
                }
                activity.startActivity(
                    Intent.createChooser(shareIntent, activity.getString(R.string.btn_share_app))
                )
            }
            .setPositiveButton(activity.getString(R.string.btn_close), null)
            .create()

        lifetimeCard.setOnClickListener {
            if (ent.lifetimeAdFree) {
                Toast.makeText(activity, R.string.pro_status_lifetime_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            InterpreterBillingManager.launchLifetimePurchase(activity) { msg ->
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        aiCard.setOnClickListener {
            if (ent.aiPro) {
                Toast.makeText(activity, R.string.pro_status_ai_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            InterpreterBillingManager.launchAiProSubscription(activity) { msg ->
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }

    private fun createPlanCard(
        activity: Activity,
        title: String,
        badge: String,
        badgeColor: String,
        price: String,
        desc: String,
        highlighted: Boolean,
        dp: (Int) -> Int
    ): LinearLayout {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(if (highlighted) Color.parseColor("#EFF6FF") else Color.parseColor("#F8FAFC"))
                setStroke(
                    dp(if (highlighted) 2 else 1),
                    Color.parseColor(if (highlighted) "#2563EB" else "#CBD5E1")
                )
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            val topRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleTv = TextView(activity).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(titleTv)

            val badgeTv = TextView(activity).apply {
                text = badge
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(badgeColor))
                    cornerRadius = dp(99).toFloat()
                }
            }
            topRow.addView(badgeTv)
            addView(topRow)

            val priceTv = TextView(activity).apply {
                text = price
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (highlighted) "#1D4ED8" else "#0F766E"))
                setPadding(0, dp(4), 0, dp(4))
            }
            addView(priceTv)

            val descTv = TextView(activity).apply {
                text = desc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#475569"))
            }
            addView(descTv)
        }
    }
}
