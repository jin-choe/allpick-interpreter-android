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
 * Google Play Billing Manager (Play Billing Library 7.1.1) — Sustainable Subscription Model:
 * - Product ID: `allpick_interpreter_pro` (SUBS)
 * - Base plans:
 *     - `monthly`: ₩4,900 / month
 *     - `yearly`:  ₩39,900 / year (~32% discount)
 * - Benefits: Zero ads, 1,500 turns/month (120/day), up to 150 chars/turn, phonetic pronunciation guide.
 */
object InterpreterBillingManager {
    const val PRODUCT_ID_PRO = "allpick_interpreter_pro"
    const val BASE_PLAN_MONTHLY = "monthly"
    const val BASE_PLAN_YEARLY = "yearly"

    private const val PREFS_NAME = "allpick_interpreter_billing_v2"
    private const val KEY_IS_PRO = "is_pro_subscribed"

    data class Entitlements(
        val isPro: Boolean
    ) {
        val isAdFree: Boolean get() = isPro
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
    private var proProductDetails: ProductDetails? = null

    @Volatile
    private var monthlyOfferToken: String? = null

    @Volatile
    private var yearlyOfferToken: String? = null

    @Volatile
    private var monthlyPriceOverride: String? = null

    @Volatile
    private var yearlyPriceOverride: String? = null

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
        return Entitlements(isPro = prefs.getBoolean(KEY_IS_PRO, false))
    }

    fun isPro(context: Context): Boolean = getEntitlements(context).isPro
    fun isAdFree(context: Context): Boolean = isPro(context)

    fun setProForState(context: Context, isPro: Boolean) {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prev = getEntitlements(ctx)
        prefs.edit().putBoolean(KEY_IS_PRO, isPro).apply()
        val next = Entitlements(isPro = isPro)
        if (next.isPro) {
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

    fun getMonthlyPriceLabel(context: Context): String =
        monthlyPriceOverride ?: context.getString(R.string.price_pro_monthly_default)

    fun getYearlyPriceLabel(context: Context): String =
        yearlyPriceOverride ?: context.getString(R.string.price_pro_yearly_default)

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
                        queryProductDetails()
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

        client.queryProductDetailsAsync(subsParams) { billingResult, queryResult ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            val list = queryResult.productDetailsList
            val details = list.firstOrNull { it.productId == PRODUCT_ID_PRO } ?: return@queryProductDetailsAsync
            proProductDetails = details
            val offers = details.subscriptionOfferDetails.orEmpty()
            val monthly = offers.firstOrNull { it.basePlanId == BASE_PLAN_MONTHLY } ?: offers.firstOrNull()
            val yearly = offers.firstOrNull { it.basePlanId == BASE_PLAN_YEARLY }

            if (monthly != null) {
                monthlyOfferToken = monthly.offerToken
                val formatted = monthly.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice
                if (!formatted.isNullOrBlank()) {
                    monthlyPriceOverride = formatted
                }
            }
            if (yearly != null) {
                yearlyOfferToken = yearly.offerToken
                val formatted = yearly.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice
                if (!formatted.isNullOrBlank()) {
                    yearlyPriceOverride = formatted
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

        val subsQuery = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        client.queryPurchasesAsync(subsQuery) { subsResult, subsPurchases ->
            val hasPro = if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
                acknowledgeIfNeeded(client, subsPurchases, PRODUCT_ID_PRO)
            } else {
                ctx?.let { getEntitlements(it).isPro } ?: false
            }

            if (ctx != null) {
                setProForState(ctx, hasPro)
                val updated = getEntitlements(ctx)
                if (onComplete != null) {
                    mainHandler.post { onComplete(updated) }
                }
            }
        }
    }

    private fun handleIncomingPurchases(purchases: List<Purchase>) {
        val client = billingClient ?: return
        val ctx = appContext ?: return
        val gotPro = acknowledgeIfNeeded(client, purchases, PRODUCT_ID_PRO)
        if (gotPro) {
            setProForState(ctx, true)
        }
    }

    private fun acknowledgeIfNeeded(
        client: BillingClient,
        purchases: List<Purchase>,
        targetProductId: String
    ): Boolean {
        var owned = false
        for (purchase in purchases) {
            if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                purchase.products.contains(targetProductId)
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

    fun launchSubscription(activity: Activity, yearly: Boolean, onMessage: (String) -> Unit) {
        init(activity)
        val client = billingClient
        if (isRobolectric() || client == null || !client.isReady) {
            ensureConnected()
            mainHandler.post { onMessage(activity.getString(R.string.billing_not_ready)) }
            return
        }
        val details = proProductDetails
        val offerToken = if (yearly) yearlyOfferToken else monthlyOfferToken
        if (details == null || offerToken.isNullOrBlank()) {
            queryProductDetails()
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
