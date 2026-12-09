package org.allpick.interpreter

import android.app.Activity
import android.content.Context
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
 * 3-Tier Google Play Billing Manager (Play Billing Library 7.1.1):
 * - Tier 1: Free Offline Interpreter (ad-supported with anti-bypass turn counter)
 * - Tier 2: Lifetime Ad-Free (INAPP one-time purchase: allpick_ad_free_lifetime, ₩9,900)
 * - Tier 3: Premium AI Online (SUBS monthly: allpick_ai_pro / basePlan: monthly, ₩9,900/mo)
 */
object InterpreterBillingManager {
    const val PRODUCT_ID_LIFETIME_AD_FREE = "allpick_ad_free_lifetime"
    const val PRODUCT_ID_AI_PRO = "allpick_ai_pro"
    const val BASE_PLAN_AI_MONTHLY = "monthly"

    private const val PREFS_NAME = "allpick_interpreter_billing"
    private const val KEY_LIFETIME_AD_FREE = "is_lifetime_ad_free"
    private const val KEY_AI_PRO = "is_ai_pro"

    data class Entitlements(
        val lifetimeAdFree: Boolean,
        val aiPro: Boolean
    ) {
        val isAdFree: Boolean get() = lifetimeAdFree || aiPro
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(Entitlements) -> Unit>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var billingClient: BillingClient? = null

    @Volatile
    private var isConnecting = false

    @Volatile
    private var lifetimeProductDetails: ProductDetails? = null

    @Volatile
    private var aiProProductDetails: ProductDetails? = null

    @Volatile
    private var aiMonthlyOfferToken: String? = null

    @Volatile
    private var lifetimePriceOverride: String? = null

    @Volatile
    private var aiMonthlyPriceOverride: String? = null

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
        if (isRobolectric()) return

        if (billingClient == null) {
            val ctx = context.applicationContext
            val purchaseListener = PurchasesUpdatedListener { billingResult, purchases ->
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                    handleIncomingPurchases(purchases)
                } else if (billingResult.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                    refreshPurchases()
                }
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
        ensureConnected()
    }

    fun getEntitlements(context: Context): Entitlements {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return Entitlements(
            lifetimeAdFree = prefs.getBoolean(KEY_LIFETIME_AD_FREE, false),
            aiPro = prefs.getBoolean(KEY_AI_PRO, false)
        )
    }

    fun isAdFree(context: Context): Boolean = getEntitlements(context).isAdFree
    fun hasAiPro(context: Context): Boolean = getEntitlements(context).aiPro

    fun setEntitlementsForState(context: Context, lifetimeAdFree: Boolean, aiPro: Boolean) {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prev = getEntitlements(ctx)
        prefs.edit()
            .putBoolean(KEY_LIFETIME_AD_FREE, lifetimeAdFree)
            .putBoolean(KEY_AI_PRO, aiPro)
            .apply()
        val next = Entitlements(lifetimeAdFree = lifetimeAdFree, aiPro = aiPro)
        if (next.isAdFree) {
            InterpreterAdManager.clearCachedAd()
        }
        if (prev != next) {
            mainHandler.post {
                for (listener in listeners) {
                    listener(next)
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

    fun getLifetimePriceLabel(context: Context): String =
        lifetimePriceOverride ?: context.getString(R.string.price_lifetime_default)

    fun getAiMonthlyPriceLabel(context: Context): String =
        aiMonthlyPriceOverride ?: context.getString(R.string.price_ai_monthly_default)

    private fun ensureConnected(onReady: (() -> Unit)? = null) {
        val client = billingClient ?: return
        if (client.isReady) {
            onReady?.invoke()
            return
        }
        if (isConnecting) return
        isConnecting = true
        try {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    isConnecting = false
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        queryAllProductDetails()
                        refreshPurchases()
                        onReady?.invoke()
                    }
                }

                override fun onBillingServiceDisconnected() {
                    isConnecting = false
                }
            })
        } catch (_: Throwable) {
            isConnecting = false
        }
    }

    private fun queryAllProductDetails() {
        val client = billingClient ?: return
        if (!client.isReady) return

        // 1. Query Tier 2 One-Time Lifetime Ad-Free (INAPP)
        val inAppParams = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID_LIFETIME_AD_FREE)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        client.queryProductDetailsAsync(inAppParams) { billingResult, list ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            val details = list.firstOrNull { it.productId == PRODUCT_ID_LIFETIME_AD_FREE } ?: return@queryProductDetailsAsync
            lifetimeProductDetails = details
            val price = details.oneTimePurchaseOfferDetails?.formattedPrice
            if (!price.isNullOrBlank()) {
                lifetimePriceOverride = price
            }
        }

        // 2. Query Tier 3 Premium AI Online Subscription (SUBS)
        val subsParams = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID_AI_PRO)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()
        client.queryProductDetailsAsync(subsParams) { billingResult, list ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            val details = list.firstOrNull { it.productId == PRODUCT_ID_AI_PRO } ?: return@queryProductDetailsAsync
            aiProProductDetails = details
            val monthlyOffer = details.subscriptionOfferDetails
                ?.firstOrNull { it.basePlanId == BASE_PLAN_AI_MONTHLY }
                ?: details.subscriptionOfferDetails?.firstOrNull()
            if (monthlyOffer != null) {
                aiMonthlyOfferToken = monthlyOffer.offerToken
                val formatted = monthlyOffer.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice
                if (!formatted.isNullOrBlank()) {
                    aiMonthlyPriceOverride = formatted
                }
            }
        }
    }

    fun refreshPurchases(onComplete: ((Entitlements) -> Unit)? = null) {
        val ctx = appContext
        if (isRobolectric()) {
            if (ctx != null) onComplete?.invoke(getEntitlements(ctx))
            return
        }
        val client = billingClient
        if (client == null || !client.isReady) {
            ensureConnected { refreshPurchases(onComplete) }
            if (ctx != null && onComplete != null) {
                mainHandler.post { onComplete(getEntitlements(ctx)) }
            }
            return
        }

        val inAppQuery = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val subsQuery = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        client.queryPurchasesAsync(inAppQuery) { inAppResult, inAppPurchases ->
            val hasLifetime = if (inAppResult.responseCode == BillingClient.BillingResponseCode.OK) {
                acknowledgeIfNeeded(client, inAppPurchases, PRODUCT_ID_LIFETIME_AD_FREE)
            } else {
                ctx?.let { getEntitlements(it).lifetimeAdFree } ?: false
            }

            client.queryPurchasesAsync(subsQuery) { subsResult, subsPurchases ->
                val hasAi = if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    acknowledgeIfNeeded(client, subsPurchases, PRODUCT_ID_AI_PRO)
                } else {
                    ctx?.let { getEntitlements(it).aiPro } ?: false
                }

                if (ctx != null) {
                    setEntitlementsForState(ctx, lifetimeAdFree = hasLifetime, aiPro = hasAi)
                    val updated = getEntitlements(ctx)
                    if (onComplete != null) {
                        mainHandler.post { onComplete(updated) }
                    }
                }
            }
        }
    }

    private fun handleIncomingPurchases(purchases: List<Purchase>) {
        val client = billingClient ?: return
        val ctx = appContext ?: return
        val current = getEntitlements(ctx)
        val gotLifetime = acknowledgeIfNeeded(client, purchases, PRODUCT_ID_LIFETIME_AD_FREE)
        val gotAi = acknowledgeIfNeeded(client, purchases, PRODUCT_ID_AI_PRO)
        setEntitlementsForState(
            ctx,
            lifetimeAdFree = current.lifetimeAdFree || gotLifetime,
            aiPro = current.aiPro || gotAi
        )
    }

    private fun acknowledgeIfNeeded(
        client: BillingClient,
        purchases: List<Purchase>,
        targetProductId: String
    ): Boolean {
        var owned = false
        for (purchase in purchases) {
            if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED
                && purchase.products.contains(targetProductId)
            ) {
                owned = true
                if (!purchase.isAcknowledged && client.isReady) {
                    val ackParams = AcknowledgePurchaseParams.newBuilder()
                        .setPurchaseToken(purchase.purchaseToken)
                        .build()
                    client.acknowledgePurchase(ackParams) {}
                }
            }
        }
        return owned
    }

    fun launchLifetimePurchase(activity: Activity, onMessage: (String) -> Unit) {
        init(activity)
        val client = billingClient
        if (isRobolectric() || client == null || !client.isReady) {
            ensureConnected()
            mainHandler.post { onMessage(activity.getString(R.string.billing_not_ready)) }
            return
        }
        val details = lifetimeProductDetails
        if (details == null) {
            queryAllProductDetails()
            mainHandler.post { onMessage(activity.getString(R.string.billing_not_ready)) }
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            mainHandler.post { onMessage(activity.getString(R.string.billing_launch_failed)) }
        }
    }

    fun launchAiProSubscription(activity: Activity, onMessage: (String) -> Unit) {
        init(activity)
        val client = billingClient
        if (isRobolectric() || client == null || !client.isReady) {
            ensureConnected()
            mainHandler.post { onMessage(activity.getString(R.string.billing_not_ready)) }
            return
        }
        val details = aiProProductDetails
        val offerToken = aiMonthlyOfferToken
        if (details == null || offerToken.isNullOrBlank()) {
            queryAllProductDetails()
            mainHandler.post { onMessage(activity.getString(R.string.billing_not_ready)) }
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
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            mainHandler.post { onMessage(activity.getString(R.string.billing_launch_failed)) }
        }
    }
}
