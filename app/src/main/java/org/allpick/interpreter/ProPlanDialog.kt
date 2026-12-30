package org.allpick.interpreter

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object ProPlanDialog {
    private data class PlanCardViews(
        val card: LinearLayout,
        val priceTv: TextView
    )

    fun show(activity: Activity) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var currentIsPro = InterpreterBillingManager.isPro(activity)
        var actionInFlight = false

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

        val statusBox = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        root.addView(statusBox)

        // Manage Subscription button (visible only when PRO is active)
        val btnManageSub = TextView(activity).apply {
            text = activity.getString(R.string.btn_manage_subscription)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#047857"))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                setStroke(dp(1), Color.parseColor("#10B981"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                InterpreterBillingManager.openManageSubscription(activity)
            }
        }
        root.addView(btnManageSub)

        val monthlyViews = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_pro_monthly_title),
            badge = activity.getString(R.string.plan_pro_monthly_badge),
            badgeColor = "#0F766E",
            price = InterpreterBillingManager.getMonthlyPriceLabel(activity),
            desc = activity.getString(R.string.plan_pro_desc),
            highlighted = false,
            dp = ::dp
        )
        root.addView(monthlyViews.card)

        val yearlyViews = createPlanCard(
            activity = activity,
            title = activity.getString(R.string.plan_pro_yearly_title),
            badge = activity.getString(R.string.plan_pro_yearly_badge),
            badgeColor = "#2563EB",
            price = InterpreterBillingManager.getYearlyPriceLabel(activity),
            desc = activity.getString(R.string.plan_pro_yearly_desc),
            highlighted = true,
            dp = ::dp
        )
        root.addView(yearlyViews.card)

        val autoRenewNote = TextView(activity).apply {
            text = activity.getString(R.string.pro_auto_renew_note)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor("#64748B"))
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        root.addView(autoRenewNote)

        fun renderState(isPro: Boolean) {
            currentIsPro = isPro
            val quota = InterpreterQuotaManager.checkQuota(activity, isPro)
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
            statusBox.text = if (isPro) {
                "${activity.getString(R.string.pro_status_active)}\n$usageText"
            } else {
                usageText
            }
            statusBox.setTextColor(Color.parseColor(if (isPro) "#047857" else "#1E40AF"))
            statusBox.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isPro) "#ECFDF5" else "#EFF6FF"))
                setStroke(dp(1), Color.parseColor(if (isPro) "#10B981" else "#93C5FD"))
                cornerRadius = dp(12).toFloat()
            }
            btnManageSub.visibility = if (isPro) View.VISIBLE else View.GONE
            monthlyViews.card.isEnabled = !isPro
            monthlyViews.card.alpha = if (isPro) 0.55f else 1.0f
            yearlyViews.card.isEnabled = !isPro
            yearlyViews.card.alpha = if (isPro) 0.55f else 1.0f
        }

        fun refreshPrices() {
            if (activity.isFinishing || activity.isDestroyed) return
            monthlyViews.priceTv.text = InterpreterBillingManager.getMonthlyPriceLabel(activity)
            yearlyViews.priceTv.text = InterpreterBillingManager.getYearlyPriceLabel(activity)
        }

        renderState(currentIsPro)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.pro_dialog_title))
            .setView(scroll)
            .setNeutralButton(activity.getString(R.string.btn_restore_purchases), null)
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

        val entitlementListener: (InterpreterBillingManager.Entitlements) -> Unit = { ent ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                val becamePro = !currentIsPro && ent.isPro
                renderState(ent.isPro)
                if (becamePro && dialog.isShowing) {
                    dialog.dismiss()
                }
            }
        }
        val priceListener: () -> Unit = {
            refreshPrices()
        }

        monthlyViews.card.setOnClickListener {
            if (currentIsPro) {
                Toast.makeText(activity, R.string.pro_status_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (actionInFlight) return@setOnClickListener
            actionInFlight = true
            InterpreterBillingManager.launchSubscription(activity, yearly = false) { msg ->
                actionInFlight = false
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            monthlyViews.card.postDelayed({ actionInFlight = false }, 2_000L)
        }

        yearlyViews.card.setOnClickListener {
            if (currentIsPro) {
                Toast.makeText(activity, R.string.pro_status_active, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (actionInFlight) return@setOnClickListener
            actionInFlight = true
            InterpreterBillingManager.launchSubscription(activity, yearly = true) { msg ->
                actionInFlight = false
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            yearlyViews.card.postDelayed({ actionInFlight = false }, 2_000L)
        }

        InterpreterBillingManager.addListener(entitlementListener)
        InterpreterBillingManager.addPriceListener(priceListener)
        dialog.setOnDismissListener {
            InterpreterBillingManager.removeListener(entitlementListener)
            InterpreterBillingManager.removePriceListener(priceListener)
        }

        dialog.show()

        // Override Restore button AFTER show() so dialog stays open during query and prevents double-click
        val restoreBtn = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
        restoreBtn?.setOnClickListener {
            if (actionInFlight) return@setOnClickListener
            actionInFlight = true
            restoreBtn.isEnabled = false
            InterpreterBillingManager.refreshPurchases { updated ->
                actionInFlight = false
                if (activity.isFinishing || activity.isDestroyed) return@refreshPurchases
                restoreBtn.isEnabled = true
                renderState(updated.isPro)
                val msg = if (updated.isPro) {
                    activity.getString(R.string.restore_success)
                } else {
                    activity.getString(R.string.restore_empty)
                }
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                if (updated.isPro && dialog.isShowing) {
                    dialog.dismiss()
                }
            }
        }

        InterpreterBillingManager.init(activity)
        InterpreterBillingManager.refreshPurchases()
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
    ): PlanCardViews {
        lateinit var priceTvRef: TextView
        val card = LinearLayout(activity).apply {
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

            priceTvRef = TextView(activity).apply {
                text = price
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (highlighted) "#1D4ED8" else "#0F766E"))
                setPadding(0, dp(4), 0, dp(4))
            }
            addView(priceTvRef)

            val descTv = TextView(activity).apply {
                text = desc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#475569"))
            }
            addView(descTv)
        }
        return PlanCardViews(card = card, priceTv = priceTvRef)
    }
}
