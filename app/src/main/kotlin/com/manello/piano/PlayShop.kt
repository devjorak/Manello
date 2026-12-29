package com.manello.piano

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.manello.piano.ui.Shop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Sells the removal of the watermark through Google Play, once and for good.
 *
 * Play remembers who paid. The app keeps the last answer, so that it also holds without a connection.
 */
class PlayShop(context: Context, private val library: Library, private val scope: CoroutineScope, private val say: (String, String) -> Unit) : Shop {
    override var isClean by mutableStateOf(library.isClean && !BuildConfig.TESTER)
        private set
    override var price by mutableStateOf<String?>(null)
        private set

    /** A build for trying things out has no shop behind it, so it can pretend. */
    override val isTrial get() = BuildConfig.TRIAL && product == null

    private var product by mutableStateOf<ProductDetails?>(null)
    private var isConnecting = false

    /**
     * What Play answers to. Play holds on to it for a while after [close], and must not hold on to the
     * whole app with it, whose piano sounds are large.
     */
    private class Ear(@Volatile var shop: PlayShop?) : PurchasesUpdatedListener, BillingClientStateListener {
        fun tell(what: PlayShop.() -> Unit) {
            val shop = shop ?: return
            shop.scope.launch { shop.what() }
        }

        override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) = tell { bought(result, purchases) }

        override fun onBillingSetupFinished(result: BillingResult) = tell {
            isConnecting = false
            if (result.responseCode == BillingResponseCode.OK) look(false) else Log.i("Manello", "No shop: ${result.debugMessage}")
        }

        override fun onBillingServiceDisconnected() = tell { isConnecting = false }
    }

    private val ear = Ear(this)

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(ear)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Asks Play what was bought and what it costs. Called whenever the app comes into view. */
    fun refresh() {
        if (BuildConfig.TESTER) return
        if (client.isReady) return look(false)
        if (isConnecting) return
        isConnecting = true
        client.startConnection(ear)
    }

    private fun look(isAsked: Boolean) {
        val ear = ear
        val wanted = QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(wanted)).build()) { result, found ->
            ear.tell {
                if (result.responseCode != BillingResponseCode.OK) return@tell
                product = found.productDetailsList.firstOrNull()
                price = product?.offer()?.formattedPrice
            }
        }
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            ear.tell {
                if (result.responseCode != BillingResponseCode.OK) {
                    if (isAsked) say("Can't reach Google Play", "Check your connection and try again.")
                    return@tell
                }
                val paid = purchases.filter { PRODUCT in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
                paid.forEach(::acknowledge)
                // A purchase that was paid back is gone from the list.
                if (paid.isNotEmpty() || !isTrial) keep(paid.isNotEmpty())
                if (isAsked) {
                    if (paid.isNotEmpty()) say("Welcome back", "Your purchase is here again. The watermark is gone.")
                    else say("Nothing found", "This Google account has not bought it. Use the account you paid with in the Play Store.")
                }
            }
        }
    }

    private fun ProductDetails.offer() = oneTimePurchaseOfferDetailsList?.firstOrNull() ?: oneTimePurchaseOfferDetails

    fun buy(activity: Activity) {
        val p = product
        if (p == null) {
            if (isTrial) keep(!isClean) else {
                refresh()
                say("Can't reach Google Play", "Check your connection, and that the app comes from the Play Store. Then try again.")
            }
            return
        }
        val item = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(p)
        p.offer()?.offerToken?.takeIf { it.isNotEmpty() }?.let(item::setOfferToken)
        val result = client.launchBillingFlow(activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(item.build())).build())
        if (result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) look(false)
        else if (result.responseCode != BillingResponseCode.OK) say("Google Play did not open", "Nothing was paid. Try again in a moment.")
    }

    override fun restore() {
        if (client.isReady) look(true) else {
            refresh()
            say("Can't reach Google Play", "Check your connection and try again in a moment.")
        }
    }

    private fun bought(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingResponseCode.OK -> for (p in purchases.orEmpty()) if (PRODUCT in p.products) when (p.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    acknowledge(p)
                    keep(true)
                    say("Thank you", "The watermark is gone, on the screen and in your videos.")
                }
                // Paid in cash or waiting for a parent. Play tells the app when it is done.
                Purchase.PurchaseState.PENDING -> say("Almost there", "The watermark goes as soon as your payment arrives.")
                else -> Unit
            }
            BillingResponseCode.USER_CANCELED -> Unit
            BillingResponseCode.ITEM_ALREADY_OWNED -> look(false)
            else -> say("That did not work", "Nothing was paid. Try again in a moment.")
        }
    }

    /** Play pays the money back when an app does not confirm a purchase within three days. */
    private fun acknowledge(p: Purchase) {
        if (!p.isAcknowledged) client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) {
            if (it.responseCode != BillingResponseCode.OK) Log.w("Manello", "Not confirmed yet: ${it.debugMessage}")
        }
    }

    private fun keep(value: Boolean) {
        isClean = value
        library.isClean = value
    }

    fun close() {
        ear.shop = null
        client.endConnection()
    }

    companion object {
        /** The product as it is called in the Play Console. */
        const val PRODUCT = "remove_watermark"
    }
}
