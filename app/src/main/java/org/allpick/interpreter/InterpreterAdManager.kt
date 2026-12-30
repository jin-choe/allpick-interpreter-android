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
 * Strict Zero-Bypass Online AdMob Manager:
 * 1. Persistent Turn Counter (SharedPreferences): Every 6 completed translations (3 each side)
 *    triggers 1 interstitial ad to keep global unit economics profitable even in low-eCPM countries.
 * 2. Hard Online Enforcement: Offline users are strictly blocked before starting speech.
 * 3. Hard Anti-AdBlock / Pending Ad Guard: When `pending_ad_due == true`, if the interstitial fails
 *    to load (offline, AdGuard, private DNS ad-blocker) or fails to show, the app DOES NOT bypass;
 *    it invokes `onBlocked(BlockReason.AD_UNAVAILABLE)` until the ad is actually watched & dismissed.
 * 4. Short-Session Restart Defense: 3 restarts after short chatting automatically sets `pending_ad_due = true`.
 */
object InterpreterAdManager {
    const val TURNS_PER_AD = 6 // 3 turns per speaker (3 + 3 = 6 cumulative turns)
    const val SHORT_SESSION_RESTART_LIMIT = 3
    const val COOLDOWN_MS = 45_000L
    private const val PENDING_WAIT_TIMEOUT_MS = 3_500L

    enum class BlockReason {
        OFFLINE,
        AD_UNAVAILABLE
    }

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
    private var pendingWaitOnProceed: (() -> Unit)? = null

    @Volatile
    private var pendingWaitOnBlocked: ((BlockReason) -> Unit)? = null

    @Volatile
    private var pendingWaitTimeoutRunnable: Runnable? = null

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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
        clearPendingWait()
    }

    fun clearCachedAd(context: Context? = null) {
        interstitialAd = null
        val waitingProceed = pendingWaitOnProceed
        clearPendingWait()
        if (context != null) {
            markAdWatchedAndReset(context)
        }
        if (waitingProceed != null) {
            mainHandler.post { waitingProceed() }
        }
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
                                val waitingProceed = pendingWaitOnProceed
                                clearPendingWait()
                                waitingProceed?.invoke()
                                return
                            }
                            interstitialAd = ad
                            val waitingAct = pendingWaitActivity
                            val waitingProceed = pendingWaitOnProceed
                            val waitingBlocked = pendingWaitOnBlocked
                            if (waitingAct != null && waitingProceed != null && waitingBlocked != null) {
                                clearPendingWait()
                                showInterstitialNow(waitingAct, waitingProceed, waitingBlocked)
                            }
                        }

                        override fun onAdFailedToLoad(error: LoadAdError) {
                            isLoading = false
                            interstitialAd = null
                            val waitingBlocked = pendingWaitOnBlocked
                            if (waitingBlocked != null) {
                                clearPendingWait()
                                // ZERO BYPASS: Do NOT proceed when an owed ad cannot be loaded!
                                val reason = if (!NetworkMonitor.isOnline(appCtx)) {
                                    BlockReason.OFFLINE
                                } else {
                                    BlockReason.AD_UNAVAILABLE
                                }
                                waitingBlocked(reason)
                            }
                            if (retryCount < 3) {
                                retryCount++
                                mainHandler.postDelayed(
                                    { preloadInterstitial(appCtx) },
                                    12_000L * retryCount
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
     * Strict Gate before starting speech or typed translation:
     * 1. Requires live internet connection (offline completely blocked for everyone).
     * 2. Pro subscribers bypass ads immediately once online.
     * 3. Free users with `pending_ad_due == true` MUST watch & dismiss an ad before proceeding.
     *    If AdMob fails to load (offline / AdGuard / DNS blocker), calls `onBlocked` and NEVER bypasses.
     */
    fun gateBeforeTranslate(
        activity: Activity,
        onProceed: () -> Unit,
        onBlocked: (BlockReason) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        // Online-only enforcement for ALL users (no offline ML Kit fallback)
        if (!NetworkMonitor.isOnline(activity)) {
            onBlocked(BlockReason.OFFLINE)
            return
        }

        if (!isPendingAdDue(activity)) {
            onProceed()
            return
        }

        if (isRobolectric()) {
            // In Robolectric unit tests without live AdMob SDK, verify hard block behavior!
            onBlocked(BlockReason.AD_UNAVAILABLE)
            return
        }

        if (interstitialAd != null) {
            showInterstitialNow(activity, onProceed, onBlocked)
            return
        }

        clearPendingWait()
        val done = AtomicBoolean(false)
        val proceedOnce = {
            if (done.compareAndSet(false, true)) {
                onProceed()
            }
        }
        val blockOnce: (BlockReason) -> Unit = { reason ->
            if (done.compareAndSet(false, true)) {
                onBlocked(reason)
            }
        }

        pendingWaitActivity = activity
        pendingWaitOnProceed = proceedOnce
        pendingWaitOnBlocked = blockOnce
        val timeout = Runnable {
            clearPendingWait()
            val reason = if (!NetworkMonitor.isOnline(activity)) {
                BlockReason.OFFLINE
            } else {
                BlockReason.AD_UNAVAILABLE
            }
            blockOnce(reason)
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
            showInterstitialNow(activity, onProceed = onComplete, onBlocked = { onComplete() })
        } else {
            preloadInterstitial(activity.applicationContext)
            onComplete()
        }
    }

    private fun clearPendingWait() {
        pendingWaitTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingWaitTimeoutRunnable = null
        pendingWaitActivity = null
        pendingWaitOnProceed = null
        pendingWaitOnBlocked = null
    }

    private fun showInterstitialNow(
        activity: Activity,
        onProceed: () -> Unit,
        onBlocked: (BlockReason) -> Unit
    ) {
        val done = AtomicBoolean(false)
        val proceedOnce = {
            if (done.compareAndSet(false, true)) {
                onProceed()
            }
        }
        val blockOnce: (BlockReason) -> Unit = { reason ->
            if (done.compareAndSet(false, true)) {
                onBlocked(reason)
            }
        }
        val ad = interstitialAd
        if (activity.isFinishing || activity.isDestroyed) return
        if (InterpreterBillingManager.isAdFree(activity)) {
            proceedOnce()
            return
        }
        if (ad == null) {
            preloadInterstitial(activity.applicationContext)
            blockOnce(BlockReason.AD_UNAVAILABLE)
            return
        }

        interstitialAd = null
        lastShownElapsedMs = SystemClock.elapsedRealtime()

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                markAdWatchedAndReset(activity.applicationContext)
                preloadInterstitial(activity.applicationContext)
                proceedOnce()
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                preloadInterstitial(activity.applicationContext)
                blockOnce(BlockReason.AD_UNAVAILABLE)
            }
        }
        try {
            ad.show(activity)
        } catch (_: Throwable) {
            preloadInterstitial(activity.applicationContext)
            blockOnce(BlockReason.AD_UNAVAILABLE)
        }
    }
}
