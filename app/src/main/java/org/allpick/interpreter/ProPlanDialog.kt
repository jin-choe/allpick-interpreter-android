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

        val isPro = InterpreterBillingManager.isPro(activity)
        val quota = InterpreterQuotaManager.checkQuota(activity, isPro)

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
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(subtitle)

        // Current usage status pill
        val usageText = if (isPro) {
            activity.getString(
                R.string.pro_quota_status,
                quota.monthlyUsed,
                quota.monthlyLimit,
                quota.dailyUsed,
                quota.dailyLimit
            )
        } else {
            activity.getString(
                R.string.free_quota_status,
                quota.dailyUsed,
                quota.dailyLimit
            )
        }
        val statusBox = TextView(activity).apply {
            text = if (isPro) {
                "${activity.getString(R.string.pro_status_active)}\n$usageText"
            } else {
                usageText
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (isPro) "#047857" else "#1E40AF"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isPro) "#ECFDF5" else "#EFF6FF"))
                setStroke(dp(1), Color.parseColor(if (isPro) "#10B981" else "#93C5FD"))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        root.addView(statusBox)

        // Card 1: Monthly PRO (₩4,900 / month)
        val monthlyCard = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_pro_monthly_title),
            badge = activity.getString(R.string.plan_pro_monthly_badge),
            badgeColor = "#0F766E",
            price = InterpreterBillingManager.getMonthlyPriceLabel(activity),
            desc = activity.getString(R.string.plan_pro_desc),
            highlighted = false,
            dp = ::dp
        )
        root.addView(monthlyCard)

        // Card 2: Yearly PRO (₩29,000 / year — ~50% OFF BEST)
        val yearlyCard = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_pro_yearly_title),
            badge = activity.getString(R.string.plan_pro_yearly_badge),
            badgeColor = "#2563EB",
            price = InterpreterBillingManager.getYearlyPriceLabel(activity),
            desc = activity.getString(R.string.plan_pro_yearly_desc),
            highlighted = true,
            dp = ::dp
        )
        root.addView(yearlyCard)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.pro_dialog_title))
            .setView(scroll)
            .setNeutralButton(activity.getString(R.string.btn_restore_purchases)) { _, _ ->
                InterpreterBillingManager.refreshPurchases { updated ->
                    val msg = if (updated.isPro) {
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

        monthlyCard.setOnClickListener {
            if (isPro) {
                Toast.makeText(activity, R.string.pro_status_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            InterpreterBillingManager.launchSubscription(activity, yearly = false) { msg ->
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        yearlyCard.setOnClickListener {
            if (isPro) {
                Toast.makeText(activity, R.string.pro_status_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            InterpreterBillingManager.launchSubscription(activity, yearly = true) { msg ->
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
