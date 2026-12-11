package io.hyperswitch.react

import androidx.annotation.RestrictTo
import io.hyperswitch.paymentsheet.PaymentResult
import org.json.JSONObject

/** Decodes the `{status, code, message}` JSON every JS exit call sends. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun parsePaymentResult(json: String): PaymentResult {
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

/** [this] as the bundle's exit JSON would carry it. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun PaymentResult.toExitJson(): String = when (this) {
    is PaymentResult.Completed -> JSONObject().put("status", data)
    is PaymentResult.Canceled -> JSONObject().put("status", "cancelled")
    is PaymentResult.Failed -> JSONObject()
        .put("status", "failed")
        .put("code", throwable.cause?.message ?: "")
        .put("message", throwable.message ?: "")
}.toString()
