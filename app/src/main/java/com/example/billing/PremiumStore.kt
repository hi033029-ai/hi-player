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
 * HiOne Premium: one non-consumable Google Play product that removes ads and turns on
 * early access. Google Play shows the price in the buyer's currency and offers the
 * payment methods it supports there (cards, Google Pay, carrier billing, PayPal and others).
 *
 * The price is set in Play Console, never in code. Premium is granted only from a purchase
 * that Google Play reports as PURCHASED; a pending payment is shown as pending, not owned.
 * The cached flag only lets the app start without waiting for Play; it is replaced by what
 * Play reports on the next refresh, so a refunded purchase loses Premium.
 */
object PremiumStore {
    /** Create this one-time product in Play Console (Monetize > Products > In-app products). */
    const val PRODUCT_ID = "hione_premium"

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

    private var client: BillingClient? = null
    private var appContext: Context? = null
    private var productDetails: ProductDetails? = null
    private val _purchaseInProgress = MutableStateFlow(false)
    /** True while Google Play's purchase sheet is open, so the button can't be tapped twice. */
    val purchaseInProgress: StateFlow<Boolean> = _purchaseInProgress.asStateFlow()

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _isPremium = MutableStateFlow(false)
    /** Ads and early-access features read this. */
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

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

    /** Opens Google Play's own purchase sheet. Returns false when it could not be opened. */
    fun buy(activity: Activity): Boolean {
        val billing = client ?: return false
        val details = productDetails ?: return false
        if (_purchaseInProgress.value || _isPremium.value) return false
        _purchaseInProgress.value = true
        _message.value = null
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build())
            )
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

    /**
     * Premium-only features check this. Builds not made for Google Play (the debug test APK)
     * unlock them so they can be tried before Premium is on sale.
     */
    fun featuresUnlocked(): Boolean = _isPremium.value || !com.example.BuildConfig.PLAY_STORE_BUILD

    /** For now the private folder is open to everyone so it can be tried on real phones. Set to false to make it Premium again. */
    const val PRIVATE_FOLDER_OPEN_FOR_TESTING = true

    fun privateFolderUnlocked(): Boolean = PRIVATE_FOLDER_OPEN_FOR_TESTING || featuresUnlocked()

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
        val cachedOwned = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OWNED, false)
        _isPremium.value = cachedOwned
        if (cachedOwned) _state.value = State.Owned
        client = BillingClient.newBuilder(app)
            .setListener(purchasesListener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
    }

    private fun loadProduct(billing: BillingClient) {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        billing.queryProductDetailsAsync(params) { result, queryResult ->
            val details = queryResult.productDetailsList.firstOrNull { it.productId == PRODUCT_ID }
            productDetails = details
            if (_isPremium.value || _state.value is State.Pending) return@queryProductDetailsAsync
            val price = details?.oneTimePurchaseOfferDetails?.formattedPrice
            _state.value = when {
                result.responseCode != BillingClient.BillingResponseCode.OK -> State.Unavailable
                price == null -> State.NotSetUp
                else -> State.ForSale(price)
            }
        }
    }

    private fun restorePurchases(billing: BillingClient) {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        billing.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                handlePurchases(purchases, fromPurchaseFlow = false)
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>, fromPurchaseFlow: Boolean) {
        val premium = purchases.filter { PRODUCT_ID in it.products }
        val owned = premium.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        val pending = premium.any { it.purchaseState == Purchase.PurchaseState.PENDING }
        when {
            owned != null -> {
                setOwned(true)
                if (fromPurchaseFlow) _message.value = "Premium is on. Thank you for supporting HiOne."
                if (!owned.isAcknowledged) acknowledge(owned)
            }
            pending -> {
                setOwned(false)
                _state.value = State.Pending
                if (fromPurchaseFlow) _message.value = "Your payment is pending. Premium turns on once Google Play confirms it."
            }
            !fromPurchaseFlow -> {
                // Play reports no Premium purchase (never bought, or refunded).
                setOwned(false)
                val price = productDetails?.oneTimePurchaseOfferDetails?.formattedPrice
                if (_state.value is State.Owned || _state.value is State.Pending) {
                    _state.value = if (price != null) State.ForSale(price) else State.NotSetUp
                }
            }
        }
    }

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

    private fun setOwned(owned: Boolean) {
        _isPremium.value = owned
        if (owned) _state.value = State.Owned
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(KEY_OWNED, owned)?.apply()
    }
}
