package io.hyperswitch.paymentsession

import android.app.Activity
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.react.PaymentExitPayload
import io.hyperswitch.react.ResultHandler
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Owner of one saved-payment-methods surface. Holds exactly what that surface's
 * replies need: the merchant completion (fired once), the latest JS confirm
 * callback (JS registers a fresh one after every confirm) and at most one
 * pending result handler.
 */
internal class HeadlessAttempt(
    @Volatile var sdkAuthorization: String,
    private val onHandler: (PaymentSessionHandler) -> Unit,
    /** Builds the map handed to the JS callback; tests substitute a JVM-only map. */
    private val newMap: () -> WritableMap = { Arguments.createMap() },
    private val updating: () -> Boolean = { false },
    /** Activity a redirect during a confirm returns to; null leaves redirects to what is on screen. */
    redirectHost: Activity? = null,
) {

    private val redirectReturn = redirectHost?.let(::RedirectReturn)

    /** The latest confirm callback JS registered; taken, not read, by [confirm]. */
    private val jsCallback = AtomicReference<Callback?>(null)
    private val handlerDelivered = AtomicBoolean(false)
    private val pendingResult = AtomicReference<ResultHandler?>(null)
    private val refusal = AtomicReference<PaymentResult?>(null)

    internal fun isUpdating(): Boolean = updating()

    internal fun refuseConfirms(result: PaymentResult) {
        jsCallback.set(null)
        refusal.set(result)
    }

    fun onPaymentSession(
        defaultMethod: ReadableMap,
        lastUsedMethod: ReadableMap,
        allMethods: ReadableArray,
        callback: Callback,
    ) {
        jsCallback.set(callback)
        if (handlerDelivered.compareAndSet(false, true)) {
            onHandler(PaymentSessionHandlerImpl(this, defaultMethod, lastUsedMethod, allMethods))
        }
    }

    fun confirm(paymentToken: String, cvc: String?, resultHandler: ResultHandler) {
        refusal.get()?.let { resultHandler(it); return }
        if (updating()) {
            resultHandler(failed("An intent update is in progress; confirm after it completes", "UPDATE_IN_PROGRESS"))
            return
        }
        if (!pendingResult.compareAndSet(null, resultHandler)) {
            resultHandler(failed("Payment confirmation already in progress for this handler", "ALREADY_IN_PROGRESS"))
            return
        }
        // A React callback can be invoked once; JS registers a new one after each confirm.
        val callback = jsCallback.getAndSet(null)
        if (callback == null) {
            pendingResult.set(null)
            resultHandler(failed("The saved payment methods are not ready to confirm", "NOT_INITIALISED"))
            return
        }
        redirectReturn?.await()
        try {
            callback.invoke(newMap().apply {
                putString("paymentToken", paymentToken)
                putString("cvc", cvc)
                putString("sdkAuthorization", sdkAuthorization)
            })
        } catch (_: Exception) {
            redirectReturn?.release()
            pendingResult.set(null)
            resultHandler(failed("The saved payment methods are not ready to confirm", "NOT_INITIALISED"))
        }
    }

    fun onExit(payload: PaymentExitPayload) {
        redirectReturn?.release()
        pendingResult.getAndSet(null)?.invoke(payload)
    }

    fun cancel() = refuse(failed("The saved payment methods session was replaced or closed", "CANCELLED"))

    /**
     * Ends this surface: a pending confirm and every later one fail with [result], and a merchant
     * still waiting for the handler gets one whose methods carry the error, so no request is left
     * unanswered.
     */
    private fun refuse(result: PaymentResult) {
        refuseConfirms(result)
        redirectReturn?.release()
        pendingResult.getAndSet(null)?.invoke(result)
        if (handlerDelivered.compareAndSet(false, true)) {
            val error = (result as? PaymentResult.Failed)?.throwable
            val failure = newMap().apply {
                putString("code", error?.cause?.message ?: "CANCELLED")
                putString("message", error?.message ?: "The saved payment methods session ended")
            }
            onHandler(PaymentSessionHandlerImpl(this, failure, failure, Arguments.createArray()))
        }
    }

    private fun failed(message: String, code: String) =
        PaymentResult.Failed(Throwable(message).apply { initCause(Throwable(code)) })
}
