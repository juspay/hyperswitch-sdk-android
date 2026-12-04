package io.hyperswitch.react

import io.hyperswitch.paymentsheet.PaymentResult
import org.json.JSONObject

/** Decodes the `{status, code, message}` JSON every JS exit call sends. */
internal fun parsePaymentResult(json: String): PaymentResult {
    val obj = try {
        JSONObject(json)
    } catch (_: Exception) {
        return PaymentResult.Failed(Throwable("Invalid result").apply { initCause(Throwable("UNKNOWN_ERROR")) })
    }
    return when (val status = obj.optString("status")) {
        "cancelled" -> PaymentResult.Canceled(status)
        "failed", "requires_payment_method", "form_invalid" -> {
            val throwable = Throwable(obj.optString("message").ifEmpty { status })
            throwable.initCause(Throwable(obj.optString("code")))
            PaymentResult.Failed(throwable)
        }
        else -> PaymentResult.Completed(status.ifEmpty { "default" })
    }
}

/**
 * A result as the bundle exits with it: its `{status, type, code, message}` JSON. Result handlers
 * are kept and settled in this form: a public API hands its caller [result], a pass-through one
 * (an embedder's glue, such as the React Native wrapper's) the [json] itself.
 */
internal class PaymentExitPayload private constructor(val json: String, private val source: PaymentResult?) {

    constructor(json: String) : this(json, null)

    /** [result] in the bundle's shape, for a result the SDK settles itself. */
    constructor(result: PaymentResult) : this(result.toExitJson(), result)

    val result: PaymentResult get() = source ?: parsePaymentResult(json)
}

/** Where a pending call's result goes. */
internal fun interface ResultHandler {

    operator fun invoke(payload: PaymentExitPayload)

    /** Settles with a result the SDK made itself (a refusal, a closed session). */
    operator fun invoke(result: PaymentResult) = invoke(PaymentExitPayload(result))

    companion object {
        fun typed(fn: (PaymentResult) -> Unit) = ResultHandler { fn(it.result) }

        fun raw(fn: (String) -> Unit) = ResultHandler { fn(it.json) }
    }
}

/** [this] as the bundle's exit JSON would carry it. */
internal fun PaymentResult.toExitJson(): String = when (this) {
    is PaymentResult.Completed -> JSONObject().put("status", data)
    is PaymentResult.Canceled -> JSONObject().put("status", "cancelled")
    is PaymentResult.Failed -> JSONObject()
        .put("status", "failed")
        .put("code", throwable.cause?.message ?: "")
        .put("message", throwable.message ?: "")
}.toString()
