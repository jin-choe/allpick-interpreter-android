package org.allpick.interpreter

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.google.android.play.core.review.ReviewManagerFactory
import java.util.Locale

/**
 * Handles Google Play official In-App Review (policy-compliant: no custom pre-gating,
 * triggered only after >= 2 successful translations with a 30-day local cooldown)
 * and one-tap diagnostic Bug Report / Feedback emails routed to contact@allpick.org.
 */
object AppFeedbackHelper {

    const val SUPPORT_EMAIL = "contact@allpick.org"
    const val MIN_SUCCESSES_FOR_REVIEW = 2
    const val REVIEW_COOLDOWN_MS = 30L * 24L * 60L * 60L * 1000L

    private const val PREFS_NAME = "allpick_feedback_prefs"
    private const val KEY_SUCCESS_COUNT = "success_action_count"
    private const val KEY_LAST_REVIEW_PROMPT_MS = "last_review_prompt_ms"

    internal fun shouldPromptReview(
        successCount: Int,
        lastPromptMs: Long,
        nowMs: Long
    ): Boolean {
        if (successCount < MIN_SUCCESSES_FOR_REVIEW) return false
        if (lastPromptMs > 0L && (nowMs - lastPromptMs) < REVIEW_COOLDOWN_MS) return false
        return true
    }

    /**
     * Records a completed translation and politely launches the official Play In-App Review
     * flow when eligible. Returns true if eligibility was met and a prompt attempt was recorded.
     */
    fun recordSuccessAndMaybePrompt(
        activity: Activity,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = activity.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextCount = prefs.getInt(KEY_SUCCESS_COUNT, 0) + 1
        val lastPromptMs = prefs.getLong(KEY_LAST_REVIEW_PROMPT_MS, 0L)

        if (!shouldPromptReview(nextCount, lastPromptMs, nowMs)) {
            prefs.edit().putInt(KEY_SUCCESS_COUNT, nextCount).apply()
            return false
        }

        prefs.edit()
            .putInt(KEY_SUCCESS_COUNT, nextCount)
            .putLong(KEY_LAST_REVIEW_PROMPT_MS, nowMs)
            .apply()

        if (isRobolectric() || activity.isFinishing || activity.isDestroyed) {
            return true
        }

        try {
            val manager = ReviewManagerFactory.create(activity)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (task.isSuccessful && !activity.isFinishing && !activity.isDestroyed) {
                    try {
                        manager.launchReviewFlow(activity, task.result)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return true
    }

    internal fun buildBugReportIntent(context: Context): Intent {
        val appName = context.getString(R.string.app_name)
        val subjectSuffix = context.getString(R.string.bug_report_email_subject)
        val bodyHint = context.getString(R.string.bug_report_email_body_hint)
        val diagnostics = buildString {
            append(bodyHint)
            append("\n\n\n---\n")
            append("App: ").append(appName).append(" (").append(context.packageName).append(")\n")
            append("Version: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
            append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
            append("Android: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Locale: ").append(Locale.getDefault().toLanguageTag())
        }
        return Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "[$appName v${BuildConfig.VERSION_NAME}] $subjectSuffix")
            putExtra(Intent.EXTRA_TEXT, diagnostics)
        }
    }

    fun openBugReportEmail(activity: Activity) {
        val intent = buildBugReportIntent(activity)
        try {
            if (intent.resolveActivity(activity.packageManager) != null) {
                val chooser = Intent.createChooser(intent, activity.getString(R.string.btn_bug_report))
                activity.startActivity(chooser)
                return
            }
        } catch (_: Throwable) {
        }
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Allpick Support Email", SUPPORT_EMAIL))
        } catch (_: Throwable) {
        }
        Toast.makeText(
            activity,
            activity.getString(R.string.bug_report_no_email_app, SUPPORT_EMAIL),
            Toast.LENGTH_LONG
        ).show()
    }

    internal fun resetForTest(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun isRobolectric(): Boolean {
        return (Build.FINGERPRINT ?: "").contains("robolectric", ignoreCase = true)
    }
}
