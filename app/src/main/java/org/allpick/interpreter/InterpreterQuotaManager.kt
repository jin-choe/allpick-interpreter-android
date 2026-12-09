package org.allpick.interpreter

import android.content.Context
import java.util.Calendar
import java.util.UUID

/**
 * Fair-Use & Anti-Abuse Quota Manager:
 * - Free tier: max 30 turns/day, max 80 characters/turn
 * - Pro subscription (₩4,900/mo or ₩29,000/yr): max 120 turns/day, 1,500 turns/month, max 150 characters/turn
 * Guarantees unit-economics profitability even under extreme heavy usage.
 */
object InterpreterQuotaManager {
    const val FREE_DAILY_LIMIT = 30
    const val FREE_MAX_CHARS = 80
    const val FREE_MAX_SPEECH_MS = 8_500L

    const val PRO_DAILY_LIMIT = 120
    const val PRO_MONTHLY_LIMIT = 1_500
    const val PRO_MAX_CHARS = 150
    const val PRO_MAX_SPEECH_MS = 15_000L

    private const val PREFS_NAME = "allpick_interpreter_quota"
    private const val KEY_DAY = "quota_day"
    private const val KEY_DAY_COUNT = "quota_day_count"
    private const val KEY_MONTH = "quota_month"
    private const val KEY_MONTH_COUNT = "quota_month_count"
    private const val KEY_DEVICE_ID = "anon_device_id"

    enum class QuotaBlockReason {
        FREE_DAILY_REACHED,
        PRO_DAILY_REACHED,
        PRO_MONTHLY_REACHED
    }

    data class QuotaCheck(
        val allowed: Boolean,
        val reason: QuotaBlockReason? = null,
        val dailyUsed: Int = 0,
        val dailyLimit: Int = FREE_DAILY_LIMIT,
        val monthlyUsed: Int = 0,
        val monthlyLimit: Int = PRO_MONTHLY_LIMIT
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun todayKey(): String {
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return "%04d-%02d-%02d".format(y, m, d)
    }

    private fun monthKey(): String {
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        return "%04d-%02d".format(y, m)
    }

    fun getDeviceId(context: Context): String {
        val p = prefs(context)
        val existing = p.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(24)
        p.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun maxChars(isPro: Boolean): Int = if (isPro) PRO_MAX_CHARS else FREE_MAX_CHARS
    fun maxSpeechDurationMs(isPro: Boolean): Long = if (isPro) PRO_MAX_SPEECH_MS else FREE_MAX_SPEECH_MS

    fun clampText(text: String, isPro: Boolean): Pair<String, Boolean> {
        val normalized = text.trim().replace(Regex("\\s+"), " ")
        val limit = maxChars(isPro)
        return if (normalized.length > limit) {
            normalized.take(limit).trim() to true
        } else {
            normalized to false
        }
    }

    fun getDailyUsed(context: Context): Int {
        val p = prefs(context)
        val today = todayKey()
        if (p.getString(KEY_DAY, "") != today) {
            p.edit().putString(KEY_DAY, today).putInt(KEY_DAY_COUNT, 0).apply()
            return 0
        }
        return p.getInt(KEY_DAY_COUNT, 0)
    }

    fun getMonthlyUsed(context: Context): Int {
        val p = prefs(context)
        val month = monthKey()
        if (p.getString(KEY_MONTH, "") != month) {
            p.edit().putString(KEY_MONTH, month).putInt(KEY_MONTH_COUNT, 0).apply()
            return 0
        }
        return p.getInt(KEY_MONTH_COUNT, 0)
    }

    fun checkQuota(context: Context, isPro: Boolean): QuotaCheck {
        val dailyUsed = getDailyUsed(context)
        val monthlyUsed = getMonthlyUsed(context)
        return if (isPro) {
            when {
                monthlyUsed >= PRO_MONTHLY_LIMIT -> QuotaCheck(
                    allowed = false,
                    reason = QuotaBlockReason.PRO_MONTHLY_REACHED,
                    dailyUsed = dailyUsed,
                    dailyLimit = PRO_DAILY_LIMIT,
                    monthlyUsed = monthlyUsed,
                    monthlyLimit = PRO_MONTHLY_LIMIT
                )
                dailyUsed >= PRO_DAILY_LIMIT -> QuotaCheck(
                    allowed = false,
                    reason = QuotaBlockReason.PRO_DAILY_REACHED,
                    dailyUsed = dailyUsed,
                    dailyLimit = PRO_DAILY_LIMIT,
                    monthlyUsed = monthlyUsed,
                    monthlyLimit = PRO_MONTHLY_LIMIT
                )
                else -> QuotaCheck(
                    allowed = true,
                    dailyUsed = dailyUsed,
                    dailyLimit = PRO_DAILY_LIMIT,
                    monthlyUsed = monthlyUsed,
                    monthlyLimit = PRO_MONTHLY_LIMIT
                )
            }
        } else {
            if (dailyUsed >= FREE_DAILY_LIMIT) {
                QuotaCheck(
                    allowed = false,
                    reason = QuotaBlockReason.FREE_DAILY_REACHED,
                    dailyUsed = dailyUsed,
                    dailyLimit = FREE_DAILY_LIMIT,
                    monthlyUsed = monthlyUsed,
                    monthlyLimit = PRO_MONTHLY_LIMIT
                )
            } else {
                QuotaCheck(
                    allowed = true,
                    dailyUsed = dailyUsed,
                    dailyLimit = FREE_DAILY_LIMIT,
                    monthlyUsed = monthlyUsed,
                    monthlyLimit = PRO_MONTHLY_LIMIT
                )
            }
        }
    }

    fun recordCompletedTranslation(context: Context) {
        val daily = getDailyUsed(context) + 1
        val monthly = getMonthlyUsed(context) + 1
        prefs(context).edit()
            .putString(KEY_DAY, todayKey())
            .putInt(KEY_DAY_COUNT, daily)
            .putString(KEY_MONTH, monthKey())
            .putInt(KEY_MONTH_COUNT, monthly)
            .apply()
    }

    fun resetForTests(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
