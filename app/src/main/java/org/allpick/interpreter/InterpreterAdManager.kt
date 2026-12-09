package org.allpick.interpreter

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Retention-first + Anti-Bypass AdMob Manager:
 * 1. Persistent Turn Counter (SharedPreferences): Every 10 completed translations (5 each side)
 *    triggers 1 interstitial ad. Killing/restarting the app NEVER resets accumulated turns.
 * 2. Pending Ad Due Guard: Marks `pending_ad_due = true` BEFORE showing the ad, and ONLY clears
 *    counters inside `onAdDismissedFullScreenContent()`. If the user force-closes to dodge the ad,
 *    the owed interstitial automatically plays the next time they tap a Speak button.
 * 3. Short-Session Restart Defense: If a user repeatedly speaks 2-3 turns and kills/restarts the
 *    app across 3 sessions to evade the 10-turn threshold, `pending_ad_due` is set automatically
 *    on the 3rd restart so the next Speak tap plays 1 interstitial cleanly.
 * 4. Policy & UX Safety: Never interrupts active mic recording or TTS playback, enforces a 60s
 *    cooldown between normal interstitials, and disables ALL ads immediately for Lifetime / AI Pro.
 */
object InterpreterAdManager {
    const val TURNS_PER_AD = 10 // 5 turns per speaker (5 + 5 = 10 cumulative turns)
    const val SHORT_SESSION_RESTART_LIMIT = 3
    const val COOLDOWN_MS = 60_000L
    private const val PENDING_WAIT_TIMEOUT_MS = 2_200L

    private const val PREFS_NAME = "allpick_interpreter_ads"
    private const val KEY_CUMULATIVE_TURNS = "cumulative_turns"
    private const val KEY_PENDING_AD_DUE = "pending_ad_due"
    private const val KEY_RESTARTS_AFTER_CHAT = "restarts_after_chat"
    private const val KEY_HAD_TURN_IN_SESSION = "had_turn_in_session"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var interstitialAd: InterstitialAd? = null

    @Volatile
    private var isLoading = false

    @Volatile
    private var retryCount = 0

    @Volatile
    private var lastShownElapsedMs = 0L

    @Volatile
    private var pendingWaitActivity: Activity? = null

    @Volatile
    private var pendingWaitCallback: (() -> Unit)? = null

    @Volatile
    private var pendingWaitTimeoutRunnable: Runnable? = null

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Called once per process launch (Application.onCreate).
     * Detects users who chat 2-3 turns and repeatedly force-kill & reopen the app to dodge ads.
     */
    fun onAppLaunch(context: Context) {
        if (InterpreterBillingManager.isAdFree(context)) return
        val p = prefs(context)
        val hadTurnLastSession = p.getBoolean(KEY_HAD_TURN_IN_SESSION, false)
        val turns = p.getInt(KEY_CUMULATIVE_TURNS, 0)
        if (hadTurnLastSession && turns > 0) {
            val restarts = p.getInt(KEY_RESTARTS_AFTER_CHAT, 0) + 1
            val editor = p.edit()
                .putBoolean(KEY_HAD_TURN_IN_SESSION, false)
                .putInt(KEY_RESTARTS_AFTER_CHAT, restarts)
            if (restarts >= SHORT_SESSION_RESTART_LIMIT) {
                editor.putBoolean(KEY_PENDING_AD_DUE, true)
            }
            editor.apply()
        } else if (hadTurnLastSession) {
            p.edit().putBoolean(KEY_HAD_TURN_IN_SESSION, false).apply()
        }
    }

    /**
     * Persists a completed translation turn immediately to disk.
     * Returns true if the cumulative threshold (10 turns) has now made an interstitial ad due.
     */
    fun recordCompletedTurn(context: Context): Boolean {
        if (InterpreterBillingManager.isAdFree(context)) return false
        val p = prefs(context)
        val newTurns = p.getInt(KEY_CUMULATIVE_TURNS, 0) + 1
        val adDue = p.getBoolean(KEY_PENDING_AD_DUE, false) || newTurns >= TURNS_PER_AD
        p.edit()
            .putInt(KEY_CUMULATIVE_TURNS, newTurns)
            .putBoolean(KEY_HAD_TURN_IN_SESSION, true)
            .putBoolean(KEY_PENDING_AD_DUE, adDue)
            .apply()
        return adDue
    }

    fun getCumulativeTurns(context: Context): Int = prefs(context).getInt(KEY_CUMULATIVE_TURNS, 0)
    fun getRestartCount(context: Context): Int = prefs(context).getInt(KEY_RESTARTS_AFTER_CHAT, 0)
    fun isPendingAdDue(context: Context): Boolean =
        !InterpreterBillingManager.isAdFree(context) && prefs(context).getBoolean(KEY_PENDING_AD_DUE, false)

    fun markAdWatchedAndReset(context: Context) {
        prefs(context).edit()
            .putInt(KEY_CUMULATIVE_TURNS, 0)
            .putInt(KEY_RESTARTS_AFTER_CHAT, 0)
            .putBoolean(KEY_PENDING_AD_DUE, false)
            .putBoolean(KEY_HAD_TURN_IN_SESSION, false)
            .apply()
    }

    fun resetAllCountersForTests(context: Context) {
        prefs(context).edit().clear().apply()
        lastShownElapsedMs = 0L
    }

    fun clearCachedAd() {
        interstitialAd = null
    }

    fun attachBanner(activity: Activity, container: ViewGroup?): AdView? {
        if (container == null) return null
        if (InterpreterBillingManager.isAdFree(activity)) {
            container.removeAllViews()
            container.visibility = View.GONE
            return null
        }
        container.visibility = View.VISIBLE
        if (isRobolectric()) return null
        return try {
            val adView = AdView(activity).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                setAdSize(AdSize.BANNER)
            }
            container.removeAllViews()
            val lp = if (container is FrameLayout) {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL
                )
            } else {
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            container.addView(adView, lp)
            adView.loadAd(AdRequest.Builder().build())
            adView
        } catch (_: Throwable) {
            null
        }
    }

    fun preloadInterstitial(context: Context) {
        if (isRobolectric() || InterpreterBillingManager.isAdFree(context)) return
        if (BuildConfig.ADMOB_INTERSTITIAL_ID.isBlank()) return
        val appCtx = context.applicationContext
        mainHandler.post {
            if (isLoading || interstitialAd != null) return@post
            isLoading = true
            try {
                InterstitialAd.load(
                    appCtx,
                    BuildConfig.ADMOB_INTERSTITIAL_ID,
                    AdRequest.Builder().build(),
                    object : InterstitialAdLoadCallback() {
                        override fun onAdLoaded(ad: InterstitialAd) {
                            isLoading = false
                            retryCount = 0
                            if (InterpreterBillingManager.isAdFree(appCtx)) {
                                interstitialAd = null
                                return
                            }
                            interstitialAd = ad
                            val waitingAct = pendingWaitActivity
                            val waitingCb = pendingWaitCallback
                            if (waitingAct != null && waitingCb != null) {
                                clearPendingWait()
                                showInterstitialNow(waitingAct, waitingCb)
                            }
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            isLoading = false
                            interstitialAd = null
                            val waitingCb = pendingWaitCallback
                            if (waitingCb != null) {
                                clearPendingWait()
                                waitingCb()
                            }
                            if (retryCount < 3) {
                                retryCount++
                                mainHandler.postDelayed(
                                    { preloadInterstitial(appCtx) },
                                    15_000L * retryCount
                                )
                            }
                        }
                    }
                )
            } catch (_: Throwable) {
                isLoading = false
                interstitialAd = null
            }
        }
    }

    /**
     * Gate before starting microphone:
     * - Normal turns (1..9): proceeds IMMEDIATELY with zero ad friction!
     * - If `pending_ad_due == true` (e.g., user dodged an owed ad or triggered 3 short restarts),
     *   shows the owed interstitial FIRST, then proceeds cleanly.
     */
    fun gateBeforeSpeak(activity: Activity, onProceed: () -> Unit) {
        if (!isPendingAdDue(activity) || isRobolectric() || activity.isFinishing || activity.isDestroyed) {
            onProceed()
            return
        }
        if (interstitialAd != null) {
            showInterstitialNow(activity, onProceed)
            return
        }
        clearPendingWait()
        val done = AtomicBoolean(false)
        val finishOnce = {
            if (done.compareAndSet(false, true)) {
                onProceed()
            }
        }
        pendingWaitActivity = activity
        pendingWaitCallback = finishOnce
        val timeout = Runnable {
            clearPendingWait()
            finishOnce()
        }
        pendingWaitTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, PENDING_WAIT_TIMEOUT_MS)
        preloadInterstitial(activity.applicationContext)
    }

    /**
     * Called right after TTS finishes speaking a completed turn.
     * Shows interstitial ONLY when `pending_ad_due == true` and cooldown is satisfied.
     */
    fun showAfterTurnIfDue(activity: Activity, onComplete: () -> Unit = {}) {
        if (!isPendingAdDue(activity) || isRobolectric() || activity.isFinishing || activity.isDestroyed) {
            onComplete()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (lastShownElapsedMs != 0L && (now - lastShownElapsedMs) < COOLDOWN_MS) {
            onComplete()
            return
        }
        if (interstitialAd != null) {
            showInterstitialNow(activity, onComplete)
        } else {
            preloadInterstitial(activity.applicationContext)
            onComplete()
        }
    }

    private fun clearPendingWait() {
        pendingWaitTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingWaitTimeoutRunnable = null
        pendingWaitActivity = null
        pendingWaitCallback = null
    }

    private fun showInterstitialNow(activity: Activity, onProceed: () -> Unit) {
        val done = AtomicBoolean(false)
        val finishOnce = {
            if (done.compareAndSet(false, true)) {
                onProceed()
            }
        }
        val ad = interstitialAd
        if (ad == null || activity.isFinishing || activity.isDestroyed || InterpreterBillingManager.isAdFree(activity)) {
            finishOnce()
            return
        }
        interstitialAd = null
        lastShownElapsedMs = SystemClock.elapsedRealtime()

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                // Only clear owed ad counters when the user actually finished/dismissed the ad!
                markAdWatchedAndReset(activity.applicationContext)
                preloadInterstitial(activity.applicationContext)
                finishOnce()
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                preloadInterstitial(activity.applicationContext)
                finishOnce()
            }
        }
        try {
            ad.show(activity)
        } catch (_: Throwable) {
            preloadInterstitial(activity.applicationContext)
            finishOnce()
        }
    }
}
