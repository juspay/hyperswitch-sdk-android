package io.hyperswitch.paymentsession

/** A payment event as client-core reports it, before it is decoded for the merchant. */
typealias PaymentEventHandler = (eventName: String, payload: Map<String, Any?>) -> Unit
