package io.hyperswitch.sdk

import androidx.annotation.RestrictTo
import io.hyperswitch.PaymentEventListener
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentsheet.PaymentRequestData
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.paymentsheet.PaymentSheet
import io.hyperswitch.view.PaymentResultListener

/**
 * An element view as [Elements.bind] takes it: the payment sheet's
 * `io.hyperswitch.view.HyperswitchElement`, or a subclass of it.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
interface BindableElement {
    /** Makes the element part of [session]. */
    fun bind(session: PaymentSession)

    fun initWidget(config: HyperswitchBaseConfiguration)

    fun setConfiguration(configuration: PaymentSheet.Configuration)

    /** A raw configuration map (mirrors the presentPaymentSheet overload). */
    fun setConfiguration(configurationMap: Map<String, Any?>)

    fun setSubscribedEvents(events: List<String>)

    fun setOnEventCallback(listener: PaymentEventListener)

    fun setSdkAuthorization(sdkAuthorization: String)

    fun onPaymentResult(listener: PaymentResultListener)

    fun onPaymentResult(onResult: (PaymentResult) -> Unit)

    /** Pass-through [onPaymentResult]: the bundle's raw result JSON out. */
    fun onPaymentResultRaw(onResult: (String) -> Unit)

    fun onPaymentConfirmButtonClick(
        callback: (data: PaymentRequestData?, onConfirmPaymentCallback: (Boolean) -> Unit) -> Unit
    )

    fun confirmPayment(callback: (PaymentResult) -> Unit)

    /** Pass-through [confirmPayment]: the bundle's raw result JSON out. */
    fun confirmPaymentRaw(callback: (String) -> Unit)
}
