package io.hyperswitch

import androidx.annotation.RestrictTo

fun interface PaymentEventListener {
    fun onPaymentEvent(event: PaymentEvent)
}

/**
 * An event delivered to `onChange`. Match on [payload] for typed fields; [eventName]
 * uses the same identifiers as `subscriptionEvents` and is derived from the payload.
 */
data class PaymentEvent(
    val payload: PaymentEventData,
) {
    val eventName: EventType get() = when (payload) {
        is PaymentEventData.CardDetailsChange -> PaymentEvents.CardDetailsChange
        is PaymentEventData.PaymentMethodChange -> PaymentEvents.PaymentMethodChange
        is PaymentEventData.FormStatusChange -> PaymentEvents.FormStatusChange
        is PaymentEventData.BillingDetailsChange -> PaymentEvents.BillingDetailsChange
        is PaymentEventData.CvcStatusChange -> CvcWidgetEvents.CvcStatusChange
    }

    companion object {
        /** Decodes an event as the bundle sends it; null for an unknown name or a malformed payload. */
        @RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
        fun fromMap(eventName: String, payload: Map<String, Any?>): PaymentEvent? =
            EventType.fromValue(eventName)
                ?.let { PaymentEventData.fromEventType(it, payload) }
                ?.let(::PaymentEvent)
    }
}
