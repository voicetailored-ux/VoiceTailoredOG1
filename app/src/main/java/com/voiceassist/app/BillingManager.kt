package com.voiceassist.app

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Real Google Play Billing integration for Tailor — offered as
 * either SubscriptionManager.PRODUCT_ID_MONTHLY ($5/month) or
 * PRODUCT_ID_YEARLY ($50/year).
 *
 * BEFORE THIS WORKS, YOU STILL NEED TO:
 * 1. Create BOTH subscription products in Google Play Console
 *    (Monetize > Subscriptions): PRODUCT_ID_MONTHLY at $5/month
 *    and PRODUCT_ID_YEARLY at $50/year, and publish at least an
 *    internal test track — Billing Library calls fail until the
 *    products exist there.
 * 2. Add a licensed tester account in Play Console so you can test real
 *    purchases without being charged.
 * 3. Server-side verification (STRONGLY recommended): send the
 *    purchase token to your backend, call the Play Developer API's
 *    purchases.subscriptions.get, and only trust it as premium if that
 *    confirms an active, non-fraudulent subscription. This class
 *    acknowledges purchases (required by Play within 3 days or they
 *    auto-refund) but does NOT do that server-side check — trusting
 *    the on-device result alone is fine for testing, not for shipping.
 */
class BillingManager(private val context: Context) {

    private var billingClient: BillingClient? = null
    private var onStateChanged: (() -> Unit)? = null

    private val subscriptionProductIds = setOf(
        SubscriptionManager.PRODUCT_ID_MONTHLY,
        SubscriptionManager.PRODUCT_ID_YEARLY
    )

    fun connect(onReady: () -> Unit = {}, onStateChanged: () -> Unit = {}) {
        this.onStateChanged = onStateChanged

        val purchasesListener = PurchasesUpdatedListener { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                purchases.forEach { handlePurchase(it) }
            }
            // USER_CANCELED and other non-OK results just leave the user on
            // the free plan — no error needed, they simply backed out. There is no free plan to fall back to here — the app's paywall screen just stays up.
        }

        billingClient = BillingClient.newBuilder(context)
            .setListener(purchasesListener)
            .enablePendingPurchases()
            .build()

        billingClient?.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    syncExistingPurchases()
                    onReady()
                }
            }

            override fun onBillingServiceDisconnected() {
                // The library will retry on the next call; nothing to do here.
            }
        })
    }

    /** Call when the app starts, so a subscription bought on another device (or reinstall) is honored. */
    private fun syncExistingPurchases() {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        billingClient?.queryPurchasesAsync(params) { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                val hasActive = purchases.any { purchase ->
                    purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                        purchase.products.any { it in subscriptionProductIds }
                }
                SubscriptionManager.setSubscribed(context, hasActive)
                purchases.forEach { handlePurchase(it) }
                onStateChanged?.invoke()
            }
        }
    }

    /** Launches the actual Play purchase sheet for the given plan. Call from an Activity. */
    fun launchPurchaseFlow(activity: Activity, productId: String, onFailure: (String) -> Unit) {
        val client = billingClient
        if (client == null || !client.isReady) {
            onFailure("Tailor isn't available right now — check your connection and try again.")
            return
        }

        val productParams = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(productId)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()

        client.queryProductDetailsAsync(productParams) { billingResult, productDetailsResult ->
            val productDetails = productDetailsResult.firstOrNull()
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK || productDetails == null) {
                onFailure("Couldn't load that Tailor plan — it may not be set up in Play Console yet.")
                return@queryProductDetailsAsync
            }

            val offerToken = productDetails.subscriptionOfferDetails?.firstOrNull()?.offerToken
            if (offerToken == null) {
                onFailure("Couldn't find a purchase option for that plan.")
                return@queryProductDetailsAsync
            }

            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(
                    listOf(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(productDetails)
                            .setOfferToken(offerToken)
                            .build()
                    )
                )
                .build()

            client.launchBillingFlow(activity, flowParams)
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        if (purchase.products.none { it in subscriptionProductIds }) return

        SubscriptionManager.setSubscribed(context, true)
        onStateChanged?.invoke()

        // Play requires acknowledgment within 3 days or it auto-refunds.
        if (!purchase.isAcknowledged) {
            val ackParams = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            billingClient?.acknowledgePurchase(ackParams) { /* best-effort */ }
        }

        // TODO: send purchase.purchaseToken to your backend here and
        // verify server-side via the Play Developer API before fully
        // trusting this for anything beyond local testing.
    }

    fun disconnect() {
        billingClient?.endConnection()
    }
}
