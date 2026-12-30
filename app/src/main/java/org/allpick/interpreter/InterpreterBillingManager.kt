package org.allpick.interpreter

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Google Play Billing Manager (Play Billing Library 8.0.0) — Sustainable Subscription Model:
 * - Product ID: `allpick_interpreter_pro` (SUBS)
 * - Base plans:
 *     - `monthly`: ₩4,900 / month
 *     - `yearly`:  ₩40,000 / year (~32% discount)
 * - Benefits: Zero ads, 1,500 turns/month (120/day), up to 150 chars/turn, phonetic pronunciation guide.
 */
object InterpreterBillingManager {
    const val PRODUCT_ID_PRO = "allpick_interpreter_pro"
    const val BASE_PLAN_MONTHLY = "monthly"
    const val BASE_PLAN_YEARLY = "yearly"

    private const val PREFS_NAME = "allpick_interpreter_billing_v2"
    private const val KEY_IS_PRO = "is_pro_subscribed"
    private const val KEY_PURCHASE_TOKEN = "last_purchase_token"
    private val ACK_RETRY_DELAYS_MS = longArrayOf(1_500L, 4_000L, 9_000L)
    private const val PURCHASE_IN_FLIGHT_TIMEOUT_MS = 15_000L

    data class Entitlements(
        val isPro: Boolean
    ) {
        val isAdFree: Boolean get() = isPro
    }

    internal data class OfferSnapshot(
        val basePlanId: String,
        val offerId: String?,
        val offerToken: String,
        val formattedPrice: String?
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val connectionLock = Any()
    private val pendingConnectCallbacks = mutableListOf<(Boolean) -> Unit>()
    private val listeners = CopyOnWriteArrayList<(Entitlements) -> Unit>()
    private val priceListeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var billingClient: BillingClient? = null

    private var isConnecting = false

    @Volatile
    private var proProductDetails: ProductDetails? = null

    @Volatile
    private var monthlyOfferToken: String? = null

    @Volatile
    private var yearlyOfferToken: String? = null

    @Volatile
    private var monthlyRawPrice: String? = null

    @Volatile
    private var yearlyRawPrice: String? = null

    @Volatile
    private var pendingMessageCallback: ((String) -> Unit)? = null

    @Volatile
    private var purchaseInFlight = false

    private val purchaseInFlightResetRunnable = Runnable {
        purchaseInFlight = false
    }

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    internal fun selectPreferredOfferSnapshot(
        offers: List<OfferSnapshot>,
        basePlanId: String
    ): OfferSnapshot? {
        return offers.firstOrNull { it.basePlanId == basePlanId && it.offerId.isNullOrEmpty() }
            ?: offers.firstOrNull { it.basePlanId == basePlanId }
    }

    private fun selectPreferredOffer(
        offers: List<ProductDetails.SubscriptionOfferDetails>,
        basePlanId: String
    ): ProductDetails.SubscriptionOfferDetails? {
        return offers.firstOrNull { it.basePlanId == basePlanId && it.offerId.isNullOrEmpty() }
            ?: offers.firstOrNull { it.basePlanId == basePlanId }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        synchronized(connectionLock) {
            if (appContext == null) {
                appContext = ctx
            }
            if (isRobolectric()) return

            if (billingClient == null) {
                val purchaseListener = PurchasesUpdatedListener { billingResult, purchases ->
                    val currentCtx = appContext ?: return@PurchasesUpdatedListener
                    handlePurchasesUpdatedInternal(currentCtx, billingResult.responseCode, purchases, null)
                }
                val pendingParams = PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .enablePrepaidPlans()
                    .build()
                billingClient = BillingClient.newBuilder(ctx)
                    .setListener(purchaseListener)
                    .enablePendingPurchases(pendingParams)
                    .build()
            }
        }
        ensureConnected(null)
    }

    private fun clearPurchaseInFlight() {
        purchaseInFlight = false
        mainHandler.removeCallbacks(purchaseInFlightResetRunnable)
    }

    fun getEntitlements(context: Context): Entitlements {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return Entitlements(isPro = prefs.getBoolean(KEY_IS_PRO, false))
    }

    fun isPro(context: Context): Boolean = getEntitlements(context).isPro
    fun isAdFree(context: Context): Boolean = isPro(context)

    fun getLastPurchaseToken(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_PURCHASE_TOKEN, "").orEmpty()
    }

    private fun savePurchaseToken(context: Context, token: String?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (token.isNullOrBlank()) {
            prefs.edit().remove(KEY_PURCHASE_TOKEN).apply()
        } else {
            prefs.edit().putString(KEY_PURCHASE_TOKEN, token).apply()
        }
    }

    fun setProForState(context: Context, isPro: Boolean) {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prev = getEntitlements(ctx)
        prefs.edit().putBoolean(KEY_IS_PRO, isPro).apply()
        if (!isPro) {
            prefs.edit().remove(KEY_PURCHASE_TOKEN).apply()
        }
        val next = Entitlements(isPro = isPro)
        if (next.isPro) {
            InterpreterAdManager.clearCachedAd(ctx)
        }
        if (prev != next) {
            runOnMain {
                for (listener in listeners) {
                    try {
                        listener(next)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun addListener(listener: (Entitlements) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (Entitlements) -> Unit) {
        listeners.remove(listener)
    }

    fun addPriceListener(listener: () -> Unit) {
        priceListeners.addIfAbsent(listener)
    }

    fun removePriceListener(listener: () -> Unit) {
        priceListeners.remove(listener)
    }

    private fun notifyPriceListeners() {
        runOnMain {
            for (listener in priceListeners) {
                try {
                    listener()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun getMonthlyPriceLabel(context: Context): String {
        val raw = monthlyRawPrice
        return if (!raw.isNullOrBlank()) {
            context.getString(R.string.price_pro_monthly_fmt, raw)
        } else {
            context.getString(R.string.price_pro_monthly_default)
        }
    }

    fun getYearlyPriceLabel(context: Context): String {
        val raw = yearlyRawPrice
        return if (!raw.isNullOrBlank()) {
            context.getString(R.string.price_pro_yearly_fmt, raw)
        } else {
            context.getString(R.string.price_pro_yearly_default)
        }
    }

    internal fun setRawPricesForTest(monthly: String?, yearly: String?) {
        monthlyRawPrice = monthly
        yearlyRawPrice = yearly
    }

    private fun drainConnectCallbacks(connected: Boolean) {
        val callbacks: List<(Boolean) -> Unit>
        synchronized(connectionLock) {
            isConnecting = false
            callbacks = pendingConnectCallbacks.toList()
            pendingConnectCallbacks.clear()
        }
        for (cb in callbacks) {
            try {
                cb(connected)
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureConnected(onReady: ((Boolean) -> Unit)? = null) {
        val client: BillingClient?
        synchronized(connectionLock) {
            client = billingClient
            if (client == null) {
                onReady?.invoke(false)
                return
            }
            if (client.isReady) {
                onReady?.invoke(true)
                return
            }
            if (onReady != null) {
                pendingConnectCallbacks.add(onReady)
            }
            if (isConnecting) return
            isConnecting = true
        }
        try {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    val ok = billingResult.responseCode == BillingClient.BillingResponseCode.OK
                    if (ok) {
                        queryProductDetails()
                        queryActivePurchases(null)
                    }
                    drainConnectCallbacks(ok)
                }

                override fun onBillingServiceDisconnected() {
                    drainConnectCallbacks(false)
                }
            })
        } catch (_: Throwable) {
            drainConnectCallbacks(false)
        }
    }

    private fun queryProductDetails() {
        val client = billingClient ?: return
        if (!client.isReady) return

        val subsParams = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID_PRO)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()

        try {
            client.queryProductDetailsAsync(subsParams) { billingResult, queryResult ->
                if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
                val list = queryResult.productDetailsList
                val details = list.firstOrNull { it.productId == PRODUCT_ID_PRO } ?: return@queryProductDetailsAsync
                proProductDetails = details
                val offers = details.subscriptionOfferDetails.orEmpty()
                // Strict base-plan matching: prefer base offer (offerId == null), NEVER cross-fallback monthly -> yearly!
                val monthly = selectPreferredOffer(offers, BASE_PLAN_MONTHLY)
                val yearly = selectPreferredOffer(offers, BASE_PLAN_YEARLY)

                if (monthly != null) {
                    monthlyOfferToken = monthly.offerToken
                    val formatted = monthly.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice
                    if (!formatted.isNullOrBlank()) {
                        monthlyRawPrice = formatted
                    }
                }
                if (yearly != null) {
                    yearlyOfferToken = yearly.offerToken
                    val formatted = yearly.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice
                    if (!formatted.isNullOrBlank()) {
                        yearlyRawPrice = formatted
                    }
                }
                notifyPriceListeners()
            }
        } catch (_: Throwable) {
        }
    }

    fun refreshPurchases(onComplete: ((Entitlements) -> Unit)? = null) {
        val ctx = appContext
        if (isRobolectric()) {
            if (ctx != null && onComplete != null) {
                runOnMain { onComplete(getEntitlements(ctx)) }
            }
            return
        }
        val client = billingClient
        if (client == null || !client.isReady) {
            ensureConnected { connected ->
                if (connected) {
                    queryActivePurchases(onComplete)
                } else if (ctx != null && onComplete != null) {
                    runOnMain { onComplete(getEntitlements(ctx)) }
                }
            }
            return
        }
        queryActivePurchases(onComplete)
    }

    private fun queryActivePurchases(onComplete: ((Entitlements) -> Unit)?) {
        val ctx = appContext
        val client = billingClient
        if (client == null || !client.isReady) {
            if (ctx != null && onComplete != null) {
                runOnMain { onComplete(getEntitlements(ctx)) }
            }
            return
        }

        val subsQuery = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        try {
            client.queryPurchasesAsync(subsQuery) { subsResult, subsPurchases ->
                if (ctx != null) {
                    applyQueriedPurchasesInternal(ctx, subsResult.responseCode, subsPurchases)
                    if (onComplete != null) {
                        val updated = getEntitlements(ctx)
                        runOnMain { onComplete(updated) }
                    }
                }
            }
        } catch (_: Throwable) {
            if (ctx != null && onComplete != null) {
                runOnMain { onComplete(getEntitlements(ctx)) }
            }
        }
    }

    internal fun applyQueriedPurchasesForTest(
        context: Context,
        responseCode: Int,
        purchases: List<Purchase>?
    ) {
        appContext = context.applicationContext
        applyQueriedPurchasesInternal(context.applicationContext, responseCode, purchases)
    }

    private fun applyQueriedPurchasesInternal(
        ctx: Context,
        responseCode: Int,
        purchases: List<Purchase>?
    ) {
        if (responseCode != BillingClient.BillingResponseCode.OK) {
            // Offline or Billing unavailable: preserve cached entitlement
            return
        }
        var hasPurchased = false
        var hasPending = false
        var activeToken: String? = null
        purchases.orEmpty().forEach { purchase ->
            if (!purchase.products.contains(PRODUCT_ID_PRO)) return@forEach
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    hasPurchased = true
                    activeToken = purchase.purchaseToken
                    if (!purchase.isAcknowledged) {
                        acknowledgeTokenWithRetry(purchase.purchaseToken, 0)
                    }
                }
                Purchase.PurchaseState.PENDING -> {
                    hasPending = true
                }
            }
        }
        when {
            hasPurchased -> {
                savePurchaseToken(ctx, activeToken)
                setProForState(ctx, true)
            }
            hasPending -> {
                // Keep existing state while pending clears
            }
            else -> {
                setProForState(ctx, false)
            }
        }
    }

    internal fun handlePurchasesUpdatedForTest(
        context: Context,
        responseCode: Int,
        purchases: List<Purchase>?,
        onMessage: ((String) -> Unit)? = null
    ) {
        appContext = context.applicationContext
        handlePurchasesUpdatedInternal(context.applicationContext, responseCode, purchases, onMessage)
    }

    private fun handlePurchasesUpdatedInternal(
        ctx: Context,
        responseCode: Int,
        purchases: List<Purchase>?,
        explicitCallback: ((String) -> Unit)?
    ) {
        clearPurchaseInFlight()
        val callback = explicitCallback ?: pendingMessageCallback
        pendingMessageCallback = null

        when (responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                var hasPurchased = false
                var hasPending = false
                var activeToken: String? = null
                purchases.orEmpty().forEach { purchase ->
                    if (!purchase.products.contains(PRODUCT_ID_PRO)) return@forEach
                    when (purchase.purchaseState) {
                        Purchase.PurchaseState.PURCHASED -> {
                            hasPurchased = true
                            activeToken = purchase.purchaseToken
                            if (!purchase.isAcknowledged) {
                                acknowledgeTokenWithRetry(purchase.purchaseToken, 0)
                            }
                        }
                        Purchase.PurchaseState.PENDING -> {
                            hasPending = true
                        }
                    }
                }
                when {
                    hasPurchased -> {
                        savePurchaseToken(ctx, activeToken)
                        setProForState(ctx, true)
                        deliverMessage(callback, ctx.getString(R.string.billing_purchase_success))
                    }
                    hasPending -> {
                        deliverMessage(callback, ctx.getString(R.string.billing_purchase_pending))
                    }
                }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                refreshPurchases()
                deliverMessage(callback, ctx.getString(R.string.billing_already_owned))
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                // Silent cancel
            }
            else -> {
                deliverMessage(callback, ctx.getString(R.string.billing_launch_failed))
            }
        }
    }

    private fun acknowledgeTokenWithRetry(purchaseToken: String, attempt: Int) {
        if (isRobolectric()) return
        val client = billingClient
        if (client == null || !client.isReady) {
            if (attempt < ACK_RETRY_DELAYS_MS.size) {
                mainHandler.postDelayed({
                    ensureConnected { connected ->
                        if (connected) acknowledgeTokenWithRetry(purchaseToken, attempt + 1)
                    }
                }, ACK_RETRY_DELAYS_MS[attempt])
            }
            return
        }
        val ackParams = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchaseToken)
            .build()
        try {
            client.acknowledgePurchase(ackParams) { result ->
                if (result.responseCode != BillingClient.BillingResponseCode.OK &&
                    attempt < ACK_RETRY_DELAYS_MS.size
                ) {
                    mainHandler.postDelayed(
                        { acknowledgeTokenWithRetry(purchaseToken, attempt + 1) },
                        ACK_RETRY_DELAYS_MS[attempt]
                    )
                }
            }
        } catch (_: Throwable) {
            if (attempt < ACK_RETRY_DELAYS_MS.size) {
                mainHandler.postDelayed(
                    { acknowledgeTokenWithRetry(purchaseToken, attempt + 1) },
                    ACK_RETRY_DELAYS_MS[attempt]
                )
            }
        }
    }

    fun launchSubscription(activity: Activity, yearly: Boolean, onMessage: (String) -> Unit) {
        init(activity)
        if (isPro(activity)) {
            deliverMessage(onMessage, activity.getString(R.string.billing_already_owned))
            return
        }
        if (purchaseInFlight) {
            return
        }
        val client = billingClient
        if (isRobolectric() || client == null || !client.isReady) {
            ensureConnected(null)
            deliverMessage(onMessage, activity.getString(R.string.billing_not_ready))
            return
        }
        val details = proProductDetails
        val offerToken = if (yearly) yearlyOfferToken else monthlyOfferToken
        if (details == null || offerToken.isNullOrBlank()) {
            queryProductDetails()
            deliverMessage(onMessage, activity.getString(R.string.billing_not_ready))
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .setOfferToken(offerToken)
                        .build()
                )
            )
            .build()

        purchaseInFlight = true
        pendingMessageCallback = onMessage
        mainHandler.removeCallbacks(purchaseInFlightResetRunnable)
        mainHandler.postDelayed(purchaseInFlightResetRunnable, PURCHASE_IN_FLIGHT_TIMEOUT_MS)

        try {
            val result = client.launchBillingFlow(activity, params)
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    // Result delivered in PurchasesUpdatedListener
                }
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                    clearPurchaseInFlight()
                    pendingMessageCallback = null
                    refreshPurchases()
                    deliverMessage(onMessage, activity.getString(R.string.billing_already_owned))
                }
                BillingClient.BillingResponseCode.USER_CANCELED -> {
                    clearPurchaseInFlight()
                    pendingMessageCallback = null
                }
                else -> {
                    clearPurchaseInFlight()
                    pendingMessageCallback = null
                    deliverMessage(onMessage, activity.getString(R.string.billing_launch_failed))
                }
            }
        } catch (_: Throwable) {
            clearPurchaseInFlight()
            pendingMessageCallback = null
            deliverMessage(onMessage, activity.getString(R.string.billing_launch_failed))
        }
    }

    fun openManageSubscription(activity: Activity): Boolean {
        val url = "https://play.google.com/store/account/subscriptions?sku=$PRODUCT_ID_PRO&package=${activity.packageName}"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            activity.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun deliverMessage(callback: ((String) -> Unit)?, message: String) {
        if (callback == null || message.isBlank()) return
        runOnMain { callback(message) }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }
}
