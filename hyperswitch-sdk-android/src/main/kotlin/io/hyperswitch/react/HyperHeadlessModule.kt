package io.hyperswitch.react

import android.util.Log
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import io.hyperswitch.paymentsession.HeadlessAttempt
import io.hyperswitch.paymentsession.WalletLaunch
import io.hyperswitch.paymentsession.WalletSupportCheck

/** Stateless: every call carries the root tag of the surface it comes from. */
class HyperHeadlessModule internal constructor(
    private val rct: ReactApplicationContext,
) : io.hyperswitch.react.codegen.NativeHyperHeadlessSpec(rct) {

    override fun getPaymentSession(
        rootTag: Double,
        paymentIntentData: ReadableMap,
        defaultPaymentMethod: ReadableMap,
        savedPaymentMethods: ReadableArray,
        callback: Callback
    ) {
        SurfaceOwners.resolve(rct, rootTag.toInt()) { owner ->
            when (owner) {
                is HeadlessAttempt ->
                    owner.onPaymentSession(paymentIntentData, defaultPaymentMethod, savedPaymentMethods, callback)
                else -> Log.w(TAG, "getPaymentSession: no headless owner for rootTag=$rootTag")
            }
        }
    }

    override fun updateWalletSupport(rootTag: Double, isSupported: Boolean) {
        SurfaceOwners.resolve(rct, rootTag.toInt()) { owner ->
            (owner as? WalletSupportCheck)?.onSupport(isSupported)
        }
    }

    override fun exitHeadless(rootTag: Double, result: ReadableMap) {
        val json = result.toExitResultJson()
        SurfaceOwners.resolve(rct, rootTag.toInt()) { owner ->
            when (owner) {
                is HeadlessAttempt -> owner.onExit(PaymentExitPayload(json))
                is WalletLaunch -> owner.onExit(PaymentExitPayload(json))
                // Its surface ended without reporting.
                is WalletSupportCheck -> owner.onSupport(false)
                is HyperFragment -> owner.notifyResult(CallbackType.CONFIRM_CVC_ACTION, json)
                else -> Log.w(TAG, "exitHeadless: no owner for rootTag=$rootTag")
            }
        }
    }

    private companion object {
        const val TAG = "HyperHeadlessModule"
    }
}
