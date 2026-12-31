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
import com.checkin.app.platform.guarded
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** The one-time sync purchase, as the setup flow needs it. [PlayPurchases] is the store's. */
interface SyncPurchases {
    /** The product's price as the store formats it, or null when the store cannot say. */
    suspend fun price(): String?

    /**
     * Runs the store's purchase sheet, tied to [accountId] so the server can match the purchase. Signed
     * out there is none, and the server gives the purchase to the account that registers it.
     */
    suspend fun buy(activity: Activity, accountId: String?): Bought

    /** The token of a purchase this store account already holds, for a purchase never verified. */
    suspend fun owned(): String?

    /** Whether the store holds a purchase still being paid for, by a slow method. */
    suspend fun pending(): Boolean

    /** The token of a paid purchase the store has not been told is delivered, or null. */
    suspend fun unacknowledged(): String?

    /**
     * Purchases paid with nobody waiting on [buy]: a [Bought.Pending] one, completing later. Each is
     * a purchase token.
     */
    val completed: Flow<String>

    /** Tells the store the purchase is delivered; unacknowledged, Play refunds it after three days. */
    suspend fun acknowledge(purchaseToken: String)

    sealed interface Bought {
        data class Purchased(val purchaseToken: String) : Bought

        /** Paid by a slow method; the purchase arrives later, through [completed]. */
        data object Pending : Bought

        data object Cancelled : Bought

        /** The store sold nothing: this store account already holds the purchase, paid or pending. */
        data object AlreadyOwned : Bought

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

    /** A [buy] waiting on the sheet, and the coroutine waiting: the listener answers only a live one. */
    private class Waiting(val bought: CompletableDeferred<SyncPurchases.Bought>, val job: Job)

    private val inFlight = AtomicReference<Waiting?>(null)

    private val _completed = MutableSharedFlow<String>(extraBufferCapacity = 1)
    override val completed: Flow<String> = _completed

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            val bought = boughtOf(result, purchases)
            // A purchase no buy is waiting for (it failed to launch, or its screen closed) goes to
            // the settler instead, or it would never be acknowledged.
            val waiting = inFlight.getAndSet(null)
            val heard = waiting != null && waiting.job.isActive && waiting.bought.complete(bought)
            if (!heard && bought is SyncPurchases.Bought.Purchased) _completed.tryEmit(bought.purchaseToken)
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    override suspend fun price(): String? = details()?.oneTimePurchaseOfferDetails?.formattedPrice

    override suspend fun buy(activity: Activity, accountId: String?): SyncPurchases.Bought {
        val details = details() ?: return SyncPurchases.Bought.Failed
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details)
        details.oneTimePurchaseOfferDetails?.offerToken?.let(product::setOfferToken)
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(product.build()))
            .apply { accountId?.let(::setObfuscatedAccountId) }
            .build()
        val waiting = Waiting(CompletableDeferred(), currentCoroutineContext().job)
        inFlight.set(waiting)
        try {
            val launched = client.launchBillingFlow(activity, params)
            if (launched.responseCode != BillingClient.BillingResponseCode.OK) return boughtOf(launched, null)
            return waiting.bought.await()
        } finally {
            inFlight.compareAndSet(waiting, null)
        }
    }

    override suspend fun owned(): String? = paid()?.purchaseToken

    override suspend fun unacknowledged(): String? = paid()?.takeIf { !it.isAcknowledged }?.purchaseToken

    override suspend fun pending(): Boolean = held(Purchase.PurchaseState.PENDING) != null

    private suspend fun paid(): Purchase? = held(Purchase.PurchaseState.PURCHASED)

    private suspend fun held(state: Int): Purchase? {
        if (!connected()) return null
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(params) { _, purchases ->
                continuation.resume(
                    purchases.firstOrNull { it.purchaseState == state && it.holdsSync() },
                )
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

    private fun Purchase.holdsSync() = productsList.any { it.productId == SyncPurchases.PRODUCT_ID }

    private fun boughtOf(result: BillingResult, purchases: List<Purchase>?): SyncPurchases.Bought {
        val purchase = purchases?.firstOrNull { it.holdsSync() }
        return when {
            result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED -> SyncPurchases.Bought.Cancelled
            result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED ->
                SyncPurchases.Bought.AlreadyOwned
            result.responseCode != BillingClient.BillingResponseCode.OK || purchase == null ->
                SyncPurchases.Bought.Failed
            purchase.purchaseState == Purchase.PurchaseState.PENDING -> SyncPurchases.Bought.Pending
            else -> SyncPurchases.Bought.Purchased(purchase.purchaseToken)
        }
    }
}

/**
 * Sees a paid purchase through to the server and the store with nobody waiting on the purchase
 * sheet: one paid by a slow method, or one whose registration did not reach the server. Play refunds
 * a purchase not acknowledged within three days, so every return to the foreground tries again,
 * while the account holds no purchase (api.md, Purchases). Signed out, it makes no store or server
 * call, and only says that a purchase completed. The store is acknowledged only once the server holds the purchase.
 */
class PurchaseSettler(
    private val account: SyncAccount,
    private val store: DeviceStore,
    private val purchases: SyncPurchases,
    private val scope: CoroutineScope,
) {
    private val listening = AtomicBoolean(false)

    private val _settled = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each purchase settled here, or completed while signed out, for a setup flow waiting on one. */
    val settled: SharedFlow<Unit> = _settled

    /** In the background: settles any purchase not yet acknowledged, and from now on each that completes. */
    fun settleSoon() {
        if (listening.compareAndSet(false, true)) {
            scope.launch { purchases.completed.collect { quietly { settle(it) } } }
        }
        scope.launch { quietly { settleUnacknowledged() } }
    }

    /** True when a purchase not yet acknowledged was verified and acknowledged now. */
    suspend fun settleUnacknowledged(): Boolean {
        if (store.token == null) return false
        return purchases.unacknowledged()?.let { settle(it) } ?: false
    }

    /** True once the server holds [purchaseToken] for this account and the store has been told. */
    suspend fun settle(purchaseToken: String): Boolean {
        if (store.token == null) {
            _settled.tryEmit(Unit)
            return false
        }
        if (store.guestPurchaseStatus != GuestPurchaseStatus.DUPLICATE) store.guestPurchaseStatus = null
        if (!account.settlePurchase(SyncPurchases.PRODUCT_ID, purchaseToken)) return false
        purchases.acknowledge(purchaseToken)
        _settled.tryEmit(Unit)
        return true
    }

    // A Keystore or billing failure: the next return to the foreground tries again.
    private suspend fun quietly(block: suspend () -> Unit) = guarded("PurchaseSettler.settle") { block() }
}
