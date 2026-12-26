package com.example.billing

import android.app.Activity
import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * HiOne Premium: three Google Play plans that all unlock the same features (no ads, early
 * access, private folder, Drive backup): a monthly subscription, a 3-month subscription and a
 * one-time lifetime purchase. Google Play shows the price in the buyer's currency and offers the
 * payment methods it supports there (cards, Google Pay, carrier billing, PayPal and others).
 *
 * The price is set in Play Console, never in code. Premium is granted only from a purchase
 * that Google Play reports as PURCHASED; a pending payment is shown as pending, not owned.
 * Every purchase must also carry Google Play's own signature ([PlayPurchaseProof]) once the app's
 * licensing key is set up. The saved purchase only lets the app start without waiting for Play; it
 * is checked the same way and replaced by what Play reports on the next refresh, so a refunded
 * purchase loses Premium.
 */
object PremiumStore {
    /** Lifetime plan. Create this one-time product in Play Console (Monetize > Products > In-app products). */
    const val PRODUCT_ID = "hione_premium"
    /** Create these two in Play Console (Monetize > Products > Subscriptions), each with one auto-renewing base plan. */
    const val MONTHLY_PRODUCT_ID = "hione_premium_monthly"
    const val QUARTERLY_PRODUCT_ID = "hione_premium_quarterly"

    /**
     * The plans on the Premium screen. [listPrice] is the price set for the plan in Play Console,
     * shown only while Google Play's own price can't be loaded; buyers always see and pay Google
     * Play's price in their own currency.
     */
    enum class Plan(val productId: String, val subscription: Boolean, val title: String, val listPrice: String, val listMicros: Long, val months: Int) {
        MONTHLY(MONTHLY_PRODUCT_ID, true, "Monthly", "US$10.00", 10_000_000L, 1),
        QUARTERLY(QUARTERLY_PRODUCT_ID, true, "Every 3 months", "US$15.00", 15_000_000L, 3),
        LIFETIME(PRODUCT_ID, false, "Lifetime", "US$20.00", 20_000_000L, 0),
    }

    /** A plan's price as Google Play reports it. */
    data class PlanPrice(val formatted: String, val micros: Long)

    private val premiumProductIds = Plan.entries.map { it.productId }.toSet()

    sealed interface State {
        /** Connecting to Google Play or loading the price. */
        data object Loading : State
        /** Play Billing can't be used here, for example an APK not installed from Google Play. */
        data object Unavailable : State
        /** Play is reachable but the product isn't set up or published yet. */
        data object NotSetUp : State
        data class ForSale(val price: String) : State
        /** The buyer chose a payment that completes later, such as cash at a shop. */
        data object Pending : State
        data object Owned : State
    }

    private const val TAG = "PremiumStore"
    private const val PREFS = "hione_premium"
    private const val KEY_OWNED = "owned"
    private const val KEY_PROOF = "purchase"
    private const val KEY_PROOF_SIGNATURE = "purchase_signature"

    private var client: BillingClient? = null
    private var appContext: Context? = null
    private val planDetails = java.util.concurrent.ConcurrentHashMap<Plan, ProductDetails>()
    private val _prices = MutableStateFlow<Map<Plan, PlanPrice>>(emptyMap())
    /** Google Play's price for each plan that is set up and published. */
    val prices: StateFlow<Map<Plan, PlanPrice>> = _prices.asStateFlow()
    private val _purchaseInProgress = MutableStateFlow(false)
    /** True while Google Play's purchase sheet is open, so the button can't be tapped twice. */
    val purchaseInProgress: StateFlow<Boolean> = _purchaseInProgress.asStateFlow()

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _isPremium = MutableStateFlow(false)
    /** Ads and early-access features read this. */
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    private val _subscription = MutableStateFlow<Plan?>(null)
    /** The subscription Google Play is renewing, so the Premium screen can offer to manage or cancel it. */
    val subscription: StateFlow<Plan?> = _subscription.asStateFlow()

    /** One short, user-facing line after a purchase attempt, or null. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        _purchaseInProgress.value = false
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> handlePurchases(purchases.orEmpty(), fromPurchaseFlow = true)
            BillingClient.BillingResponseCode.USER_CANCELED -> _message.value = null
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
            else -> {
                Log.w(TAG, "Purchase ended with code ${result.responseCode}")
                _message.value = "The purchase didn't go through. Nothing was charged by HiOne. Try again."
            }
        }
    }

    /** Connects to Google Play, loads the price and restores an earlier purchase. Safe to call often. */
    fun refresh(context: Context? = null) {
        context?.let { start(it) }
        val billing = client ?: return
        if (billing.isReady) {
            loadProduct(billing)
            restorePurchases(billing)
            return
        }
        if (_state.value !is State.Owned) _state.value = State.Loading
        billing.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    loadProduct(billing)
                    restorePurchases(billing)
                } else if (!_isPremium.value) {
                    _state.value = State.Unavailable
                }
            }
            override fun onBillingServiceDisconnected() {
                // enableAutoServiceReconnection() reconnects on the next call.
            }
        })
    }

    /** Opens Google Play's own purchase sheet for [plan]. Returns false when it could not be opened. */
    fun buy(activity: Activity, plan: Plan = Plan.LIFETIME): Boolean {
        val billing = client ?: return false
        val details = planDetails[plan] ?: return false
        if (_purchaseInProgress.value || _isPremium.value) return false
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details)
        if (plan.subscription) {
            val offer = baseOffer(details) ?: return false
            productParams.setOfferToken(offer.offerToken)
        }
        _purchaseInProgress.value = true
        _message.value = null
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams.build()))
            .build()
        val result = billing.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _purchaseInProgress.value = false
            Log.w(TAG, "Couldn't open purchase sheet, code ${result.responseCode}")
            _message.value = "Google Play couldn't open the purchase. Try again in a moment."
            return false
        }
        return true
    }

    fun clearMessage() { _message.value = null }

    /** Google Play's own page for changing or cancelling [plan]. */
    fun manageSubscriptionUrl(context: Context, plan: Plan): String =
        "https://play.google.com/store/account/subscriptions?sku=${plan.productId}&package=${context.packageName}"

    /**
     * Premium-only features check this. Builds not made for Google Play (the debug test APK)
     * unlock them so they can be tried before Premium is on sale.
     */
    fun featuresUnlocked(): Boolean = _isPremium.value || !com.example.BuildConfig.PLAY_STORE_BUILD

    /**
     * True only in the test APK, where Premium can't be bought, so the private folder, MP3 converter,
     * equalizers and Colourful themes can be tried on real phones. The build refuses to turn this on
     * for a Google Play release, where only a Google Play purchase unlocks them.
     */
    val OPEN_FOR_TESTING: Boolean = com.example.BuildConfig.PREMIUM_OPEN_FOR_TESTING

    fun privateFolderUnlocked(): Boolean = OPEN_FOR_TESTING || featuresUnlocked()

    /** MP3 converter, equalizers and Colourful themes check this. */
    fun premiumExtrasUnlocked(): Boolean = OPEN_FOR_TESTING || featuresUnlocked()

    private val _premiumRequested = MutableStateFlow(false)

    /** True when someone tapped a Premium feature without Premium: HiOne opens Settings at the Premium section. */
    val premiumRequested: StateFlow<Boolean> = _premiumRequested.asStateFlow()

    fun showPremium() { _premiumRequested.value = true }

    fun premiumShown() { _premiumRequested.value = false }

    /** Starts the cached Premium state early so Premium features know it at launch. */
    /** Called when HiOne starts: checks Google Play for an earlier Premium purchase right away. */
    fun init(context: Context) {
        start(context)
        refresh()
    }

    private fun start(context: Context) {
        if (client != null) return
        val app = context.applicationContext
        appContext = app
        val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedPurchase = saved.getString(KEY_PROOF, null)?.let { json ->
            runCatching { Purchase(json, saved.getString(KEY_PROOF_SIGNATURE, null).orEmpty()) }.getOrNull()
        }
        // With the licensing key set up, an edited "owned" flag is worth nothing without Google's signature.
        val cachedOwned = if (com.example.BuildConfig.PLAY_LICENSE_KEY.isEmpty()) saved.getBoolean(KEY_OWNED, false)
            else savedPurchase != null && isPaidPremium(savedPurchase) && isGenuine(savedPurchase)
        _isPremium.value = cachedOwned
        if (cachedOwned) {
            _state.value = State.Owned
            _subscription.value = subscriptionIn(listOfNotNull(savedPurchase))
        }
        client = BillingClient.newBuilder(app)
            .setListener(purchasesListener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
    }

    /** The auto-renewing base plan of a subscription (the offer with no offer id), or its first offer. */
    private fun baseOffer(details: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails.orEmpty()
        return offers.firstOrNull { it.offerId == null } ?: offers.firstOrNull()
    }

    private fun priceOf(plan: Plan, details: ProductDetails): PlanPrice? =
        if (plan.subscription) {
            baseOffer(details)?.pricingPhases?.pricingPhaseList?.lastOrNull()?.let { PlanPrice(it.formattedPrice, it.priceAmountMicros) }
        } else {
            details.oneTimePurchaseOfferDetails?.let { PlanPrice(it.formattedPrice, it.priceAmountMicros) }
        }

    /** The cheapest plan's price, for the one-line "Get Premium" button text. */
    private fun lowestPrice(): String? = _prices.value.values.minByOrNull { it.micros }?.formatted

    private fun loadProduct(billing: BillingClient) {
        val remaining = java.util.concurrent.atomic.AtomicInteger(2)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        fun query(type: String, plans: List<Plan>) {
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(plans.map {
                    QueryProductDetailsParams.Product.newBuilder().setProductId(it.productId).setProductType(type).build()
                })
                .build()
            billing.queryProductDetailsAsync(params) { result, queryResult ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    for (plan in plans) {
                        val details = queryResult.productDetailsList.firstOrNull { it.productId == plan.productId }
                        if (details != null && priceOf(plan, details) != null) planDetails[plan] = details else planDetails.remove(plan)
                    }
                } else {
                    failed.set(true)
                }
                if (remaining.decrementAndGet() > 0) return@queryProductDetailsAsync
                _prices.value = planDetails.mapNotNull { (plan, details) -> priceOf(plan, details)?.let { plan to it } }.toMap()
                if (_isPremium.value || _state.value is State.Pending) return@queryProductDetailsAsync
                val price = lowestPrice()
                _state.value = when {
                    price != null -> State.ForSale(price)
                    failed.get() -> State.Unavailable
                    else -> State.NotSetUp
                }
            }
        }
        query(BillingClient.ProductType.SUBS, Plan.entries.filter { it.subscription })
        query(BillingClient.ProductType.INAPP, Plan.entries.filter { !it.subscription })
    }

    /** Asks Google Play for both one-time and subscription purchases, then decides Premium from both together. */
    private fun restorePurchases(billing: BillingClient) {
        val inApp = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        billing.queryPurchasesAsync(inApp) { inAppResult, inAppPurchases ->
            if (inAppResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            val subs = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
            billing.queryPurchasesAsync(subs) { subsResult, subsPurchases ->
                // If subscriptions can't be read, only a lifetime purchase may turn Premium on;
                // never turn it off on a partial answer.
                if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    handlePurchases(inAppPurchases + subsPurchases, fromPurchaseFlow = false)
                } else if (inAppPurchases.any { p -> PRODUCT_ID in p.products && p.purchaseState == Purchase.PurchaseState.PURCHASED }) {
                    handlePurchases(inAppPurchases, fromPurchaseFlow = false)
                }
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>, fromPurchaseFlow: Boolean) {
        val paid = purchases.filter(::isPaidPremium)
        val genuine = paid.filter(::isGenuine)
        if (genuine.size < paid.size) Log.w(TAG, "A purchase didn't carry Google Play's signature")
        val owned = genuine.firstOrNull { PRODUCT_ID in it.products } ?: genuine.firstOrNull()
        val pending = purchases.any { p ->
            p.purchaseState == Purchase.PurchaseState.PENDING && p.products.any { it in premiumProductIds }
        }
        when {
            owned != null -> {
                setOwned(owned)
                _subscription.value = subscriptionIn(genuine)
                if (fromPurchaseFlow) _message.value = "Premium is on. Thank you for supporting HiOne."
                genuine.filterNot { it.isAcknowledged }.forEach(::acknowledge)
            }
            fromPurchaseFlow && paid.isNotEmpty() ->
                _message.value = "HiOne couldn't confirm this purchase with Google Play. Tap Restore purchase to check again."
            pending -> {
                setOwned(null)
                _state.value = State.Pending
                if (fromPurchaseFlow) _message.value = "Your payment is pending. Premium turns on once Google Play confirms it."
            }
            !fromPurchaseFlow -> {
                // Play reports no Premium purchase (never bought, or refunded).
                setOwned(null)
                val price = lowestPrice()
                if (_state.value is State.Owned || _state.value is State.Pending) {
                    _state.value = if (price != null) State.ForSale(price) else State.NotSetUp
                }
            }
        }
    }

    private fun isPaidPremium(purchase: Purchase): Boolean =
        purchase.purchaseState == Purchase.PurchaseState.PURCHASED && purchase.products.any { it in premiumProductIds }

    /** Until the licensing key is set up there is nothing to check against, so Play's own answer is used. */
    private fun isGenuine(purchase: Purchase): Boolean {
        val key = com.example.BuildConfig.PLAY_LICENSE_KEY
        return key.isEmpty() || PlayPurchaseProof.isFromGooglePlay(purchase.originalJson, purchase.signature, key)
    }

    private fun subscriptionIn(purchases: List<Purchase>): Plan? =
        Plan.entries.firstOrNull { plan -> plan.subscription && purchases.any { plan.productId in it.products } }

    private fun acknowledge(purchase: Purchase) {
        val billing = client ?: return
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
        // Google Play refunds purchases that stay unacknowledged for 3 days; the next refresh retries.
        billing.acknowledgePurchase(params) { result ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Acknowledge failed with code ${result.responseCode}")
            }
        }
    }

    /** Turns Premium on for [purchase], or off when it is null, and saves it for the next start. */
    private fun setOwned(purchase: Purchase?) {
        _isPremium.value = purchase != null
        if (purchase != null) _state.value = State.Owned else _subscription.value = null
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putBoolean(KEY_OWNED, purchase != null)
            ?.putString(KEY_PROOF, purchase?.originalJson)
            ?.putString(KEY_PROOF_SIGNATURE, purchase?.signature)
            ?.apply()
    }
}
