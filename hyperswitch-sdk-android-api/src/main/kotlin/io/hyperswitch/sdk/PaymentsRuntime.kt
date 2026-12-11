package io.hyperswitch.sdk

import android.app.Activity
import androidx.annotation.RestrictTo
import io.hyperswitch.PaymentEventSubscriptionBuilder
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentsession.PaymentSessionLauncher
import io.hyperswitch.paymentsheet.PaymentResult

/**
 * The payment sheet's side of [Hyperswitch.init] and of a [PaymentSession], implemented by the
 * payment sheet as [PaymentsRuntime.ENTRY_CLASS]. An app without the payment sheet has none.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
interface PaymentsRuntimeEntry {
    /** Boots the payments React host ahead of the first payment session. */
    fun warmUp(activity: Activity)

    /** What a [PaymentSession] of [activity] runs on. */
    fun sessionLauncher(activity: Activity, configuration: HyperswitchBaseConfiguration?): PaymentSessionLauncher
}

/** What the payment sheet's launcher does for its [PaymentSession] beyond presenting the sheet. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
interface PaymentSessionRuntime {
    /** The session's identity in JS: the root tag of its prefetch surface. */
    val sessionTag: Int?

    /** True while an updateIntent is in flight. */
    val isUpdatingIntent: Boolean

    /** The `allowedPaymentMethods` JSON Google's `PayButton` is drawn from. */
    val googlePayAllowedPaymentMethods: String

    /** Resolves once the session's runtime is ready to present. */
    suspend fun awaitReady()

    fun updateIntent(
        authorizationProvider: (onAuthorization: (String) -> Unit) -> Unit,
        onResult: (Result<String>) -> Unit,
    )

    /** Stops the session's surfaces. */
    fun close()

    /** Pass-through both ways: a raw configuration map in, and the bundle's raw result JSON out. */
    fun presentPaymentSheetRaw(
        configurationMap: Map<String, Any?>,
        subscribe: (PaymentEventSubscriptionBuilder.() -> Unit)?,
        resultCallback: (String) -> Unit,
    )

    fun canMakePayment(callback: (Boolean) -> Unit)

    fun isGooglePaySupported(callback: (Boolean) -> Unit)

    fun launchGooglePay(resultHandler: (PaymentResult) -> Unit)

    /** Pass-through [launchGooglePay]: the bundle's raw result JSON out. */
    fun launchGooglePayRaw(resultHandler: (String) -> Unit)
}

/** Finds the payment sheet by its class name, so that this library does not depend on it. */
internal object PaymentsRuntime {
    /** Kept by hyperswitch-sdk-android's consumer rules. */
    const val ENTRY_CLASS = "io.hyperswitch.sdk.HyperswitchPaymentsRuntime"

    /** The payment sheet's entry point, or null when the app does not include it. */
    val entry: PaymentsRuntimeEntry? by lazy {
        try {
            Class.forName(ENTRY_CLASS).getField("INSTANCE").get(null) as? PaymentsRuntimeEntry
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    fun require(): PaymentsRuntimeEntry = entry ?: throw IllegalStateException(
        "Payment sessions and elements are in io.hyperswitch:hyperswitch-sdk-android; add it to the app's dependencies."
    )
}
