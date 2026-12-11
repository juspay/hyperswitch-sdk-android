package io.hyperswitch.view

import io.hyperswitch.paymentsheet.PaymentResult

/**
 * Functional interface for listening to payment results.
 * Unified interface used by both native and React Native callers.
 */
fun interface PaymentResultListener {
    fun onPaymentResult(result: PaymentResult)
}
