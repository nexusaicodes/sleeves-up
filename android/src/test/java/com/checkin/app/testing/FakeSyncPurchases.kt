package com.checkin.app.testing

import android.app.Activity
import com.checkin.app.sync.SyncPurchases
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow

/** The store's side: a price, and nothing bought unless a test says so. */
class FakeSyncPurchases(var held: String? = null) : SyncPurchases {
    val acknowledged = mutableListOf<String>()

    var priced: String? = "₹199"
    var paying = false

    override suspend fun price(): String? = priced

    override suspend fun buy(activity: Activity, accountId: String?) = SyncPurchases.Bought.Cancelled

    /** Held open to keep the purchase step's own check running. */
    var checking: CompletableDeferred<Unit>? = null

    override suspend fun owned(): String? {
        checking?.await()
        return held
    }

    override suspend fun pending(): Boolean = paying

    override suspend fun unacknowledged(): String? = held?.takeIf { it !in acknowledged }

    override val completed = MutableSharedFlow<String>()

    /** The store's sheet, paid. */
    fun sell(token: String): SyncPurchases.Bought {
        held = token
        return SyncPurchases.Bought.Purchased(token)
    }

    override suspend fun acknowledge(purchaseToken: String) {
        acknowledged += purchaseToken
    }
}
