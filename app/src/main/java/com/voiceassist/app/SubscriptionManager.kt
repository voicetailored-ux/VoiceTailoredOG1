package com.voiceassist.app

import android.content.Context

/**
 * Tailor requires an active subscription to use at all — there is no
 * free tier. isSubscribed() is the single gate: every real feature in
 * the app (wake word, screen reading/control, the AI, surroundings
 * description, everything) should be blocked behind it. The only thing
 * that should ever work without a subscription is the paywall/purchase
 * screen itself.
 *
 * Pricing: $5/month or $50/year (see MONTHLY_PRICE_DISPLAY /
 * YEARLY_PRICE_DISPLAY below).
 *
 * BILLING INTEGRATION — real Play Billing lives in BillingManager.kt.
 * Remaining setup steps (can't be done from code):
 *   1. Create TWO subscription products in Google Play Console:
 *      - ID PRODUCT_ID_MONTHLY ("tailor_subscription_monthly"), $5/month
 *      - ID PRODUCT_ID_YEARLY ("tailor_subscription_yearly"), $50/year
 *      Publish both to at least an internal test track.
 *   2. Add a licensed tester account so you can test purchases for free.
 *   3. Add server-side purchase verification (Play Developer API)
 *      before fully trusting a purchase — see the TODO in
 *      BillingManager.handlePurchase(). This matters more now than it
 *      did before, since a spoofed "subscribed" flag would grant full
 *      app access, not just some optional extras.
 */
object SubscriptionManager {
    private const val PREFS = "tailor_prefs"
    private const val KEY_SUBSCRIBED = "is_subscribed"

    const val MONTHLY_PRICE_DISPLAY = "$5/month"
    const val YEARLY_PRICE_DISPLAY = "$50/year"

    // Must match the subscription product IDs you create in Google Play
    // Console when you wire up real billing (see the class comment above).
    const val PRODUCT_ID_MONTHLY = "tailor_subscription_monthly"
    const val PRODUCT_ID_YEARLY = "tailor_subscription_yearly"

    fun isSubscribed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SUBSCRIBED, false)

    fun setSubscribed(context: Context, subscribed: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SUBSCRIBED, subscribed).apply()
    }
}
