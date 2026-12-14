package com.checkin.app.sync

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The one-time sync purchase, as the setup flow needs it. [PlayPurchases] is the store's. */
interface SyncPurchases {
    /** The product's price as the store formats it, or null when the store cannot say. */
    suspend fun price(): String?

    /** Runs the store's purchase sheet, tied to [accountId] so the server can match the purchase. */
    suspend fun buy(activity: Activity, accountId: String): Bought

    /** The token of a purchase this store account already holds, for a purchase never verified. */
    suspend fun owned(): String?

    /** Tells the store the purchase is delivered; unacknowledged, Play refunds it after three days. */
    suspend fun acknowledge(purchaseToken: String)

    sealed interface Bought {
        data class Purchased(val purchaseToken: String) : Bought

        /** Paid by a slow method; the purchase arrives later, through [owned]. */
        data object Pending : Bought

        data object Cancelled : Bought

        data object Failed : Bought
    }

    companion object {
        /** The Play Console product id of the one-time sync purchase. */
        const val PRODUCT_ID = "sync_lifetime"
    }
}

/**
 * [SyncPurchases] over Play Billing. Connects on first use and keeps the connection, which the
 * library re-establishes by itself ([BillingClient.Builder.enableAutoServiceReconnection]).
 */
class PlayPurchases(context: Context) : SyncPurchases {

    private var inFlight: CompletableDeferred<SyncPurchases.Bought>? = null

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases -> inFlight?.complete(boughtOf(result, purchases)) }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    override suspend fun price(): String? = details()?.oneTimePurchaseOfferDetails?.formattedPrice

    override suspend fun buy(activity: Activity, accountId: String): SyncPurchases.Bought {
        val details = details() ?: return SyncPurchases.Bought.Failed
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details)
        details.oneTimePurchaseOfferDetails?.offerToken?.let(product::setOfferToken)
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(product.build()))
            .setObfuscatedAccountId(accountId)
            .build()
        val waiting = CompletableDeferred<SyncPurchases.Bought>().also { inFlight = it }
        val launched = client.launchBillingFlow(activity, params)
        if (launched.responseCode != BillingClient.BillingResponseCode.OK) {
            return boughtOf(launched, null)
        }
        return waiting.await()
    }

    override suspend fun owned(): String? {
        if (!connected()) return null
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(params) { _, purchases ->
                val token = purchases.firstOrNull {
                    it.purchaseState == Purchase.PurchaseState.PURCHASED && SyncPurchases.PRODUCT_ID in it.products
                }?.purchaseToken
                continuation.resume(token)
            }
        }
    }

    override suspend fun acknowledge(purchaseToken: String) {
        if (!connected()) return
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken).build()
        suspendCancellableCoroutine { continuation -> client.acknowledgePurchase(params) { continuation.resume(Unit) } }
    }

    private suspend fun details(): ProductDetails? {
        if (!connected()) return null
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(SyncPurchases.PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryProductDetailsAsync(params) { _, result ->
                continuation.resume(result.productDetailsList.firstOrNull())
            }
        }
    }

    private suspend fun connected(): Boolean {
        if (client.isReady) return true
        return suspendCancellableCoroutine { continuation ->
            client.startConnection(
                object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (continuation.isActive) {
                            continuation.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
            )
        }
    }

    private fun boughtOf(result: BillingResult, purchases: List<Purchase>?): SyncPurchases.Bought {
        val purchase = purchases?.firstOrNull { SyncPurchases.PRODUCT_ID in it.products }
        return when {
            result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED -> SyncPurchases.Bought.Cancelled
            result.responseCode != BillingClient.BillingResponseCode.OK || purchase == null ->
                SyncPurchases.Bought.Failed
            purchase.purchaseState == Purchase.PurchaseState.PENDING -> SyncPurchases.Bought.Pending
            else -> SyncPurchases.Bought.Purchased(purchase.purchaseToken)
        }
    }
}
