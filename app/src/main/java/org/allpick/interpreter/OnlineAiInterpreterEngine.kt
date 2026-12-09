package org.allpick.interpreter

import android.content.Context
import java.util.Calendar

/**
 * Phase-2 ready client gateway for Tier 3: Premium AI Online (₩9,900/month).
 * - Keeps API keys strictly out of the APK by routing through a Cloudflare Workers / NAS proxy
 *   configured via BuildConfig.AI_PROXY_URL.
 * - Tracks monthly AI natural-voice allowance (10 hours = 36,000 sec/month) so heavy usage
 *   automatically falls back to fast AI + device TTS (~₩80/hr), guaranteeing zero deficit.
 */
object OnlineAiInterpreterEngine {
    const val MONTHLY_AI_VOICE_ALLOWANCE_SECONDS: Long = 36_000L // 10 hours / month

    private const val PREFS_NAME = "allpick_interpreter_ai_usage"
    private const val KEY_USAGE_MONTH = "usage_month"
    private const val KEY_SECONDS_USED = "seconds_used"

    fun isProxyConfigured(): Boolean = BuildConfig.AI_PROXY_URL.isNotBlank()

    fun getMonthlySecondsUsed(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentMonth = currentYearMonthKey()
        val storedMonth = prefs.getString(KEY_USAGE_MONTH, "")
        if (storedMonth != currentMonth) {
            prefs.edit()
                .putString(KEY_USAGE_MONTH, currentMonth)
                .putLong(KEY_SECONDS_USED, 0L)
                .apply()
            return 0L
        }
        return prefs.getLong(KEY_SECONDS_USED, 0L)
    }

    fun addMonthlySecondsUsed(context: Context, seconds: Long) {
        if (seconds <= 0L) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = getMonthlySecondsUsed(context)
        prefs.edit()
            .putString(KEY_USAGE_MONTH, currentYearMonthKey())
            .putLong(KEY_SECONDS_USED, current + seconds)
            .apply()
    }

    fun shouldUseNaturalAiVoice(context: Context): Boolean =
        getMonthlySecondsUsed(context) < MONTHLY_AI_VOICE_ALLOWANCE_SECONDS

    private fun currentYearMonthKey(): String {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return "$year-$month"
    }
}
