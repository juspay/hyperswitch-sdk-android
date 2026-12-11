package io.hyperswitch.demoapp.core

import android.content.Context
import androidx.core.content.edit
import com.github.kittinunf.fuel.Fuel
import com.github.kittinunf.fuel.core.FuelError
import com.github.kittinunf.fuel.core.Handler
import com.github.kittinunf.fuel.core.Request
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class PaymentIntent(
    val publishableKey: String,
    val profileId: String,
    val sdkAuthorization: String,
    val paymentId: String,
    val amount: Money,
)

data class PaymentMethodSessionCredentials(
    val publishableKey: String,
    val profileId: String,
    val sdkAuthorization: String,
)

class DemoServerException(message: String) : Exception(message)

class DemoServer(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) = prefs.edit { putString(KEY_SERVER_URL, value.trimEnd('/')) }

    suspend fun isReachable(url: String = baseUrl): Boolean =
        runCatching { Fuel.get("$url/health").timeout(TIMEOUT_MS).awaitJson() }.isSuccess

    suspend fun createPaymentIntent(): PaymentIntent {
        val json = Fuel.get("$baseUrl/create-payment-intent").awaitJson()
        return PaymentIntent(
            publishableKey = json.getString("publishableKey"),
            profileId = json.optString("profileId"),
            sdkAuthorization = json.getString("sdkAuthorization"),
            paymentId = json.optString("paymentId"),
            amount = Money(100, "USD"),
        )
    }

    suspend fun updatePaymentIntent(paymentId: String, amount: Money): String =
        Fuel.post("$baseUrl/update-payment")
            .jsonBody(
                JSONObject()
                    .put("paymentId", paymentId)
                    .put("currency", amount.currency)
                    .put("amount", amount.minorUnits)
            )
            .awaitJson()
            .getString("sdkAuthorization")

    suspend fun createPaymentMethodSession(): PaymentMethodSessionCredentials {
        val json = Fuel.post("$baseUrl/create-payment-method-session")
            .jsonBody(PAYMENT_METHOD_SESSION_BODY)
            .awaitJson()
        return PaymentMethodSessionCredentials(
            publishableKey = json.getString("publishableKey"),
            profileId = json.optString("profileId"),
            sdkAuthorization = json.getString("sdkAuthorization"),
        )
    }

    suspend fun netceteraApiKey(): String? =
        runCatching { Fuel.get("$baseUrl/netcetera-sdk-api-key").awaitJson().getString("netceteraApiKey") }
            .getOrNull()

    private fun Request.jsonBody(body: JSONObject): Request =
        header("Content-Type" to "application/json").body(body.toString())

    private suspend fun Request.awaitJson(): JSONObject = suspendCancellableCoroutine { continuation ->
        val request = responseString(object : Handler<String> {
            override fun success(value: String) {
                runCatching { JSONObject(value) }
                    .onSuccess { continuation.resume(it) }
                    .onFailure { continuation.resumeWithException(DemoServerException("The server sent a response that is not JSON")) }
            }

            override fun failure(error: FuelError) {
                val detail = runCatching { JSONObject(String(error.errorData)).optString("error") }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                continuation.resumeWithException(
                    DemoServerException(detail ?: "Could not reach $baseUrl")
                )
            }
        })
        continuation.invokeOnCancellation { request.cancel() }
    }

    companion object {
        const val PREFS_NAME = "HyperswitchPrefs"
        const val KEY_SERVER_URL = "server_url"
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:5252"

        // Gateway where the mock server creates `/v1/payment-method-sessions`
        // (matches PM_SESSION_BASE_URL in .env; the SDK appends `/api` itself).
        const val PM_SESSION_COMMON_ENDPOINT = "https://app.hyperswitch.io"
        private const val TIMEOUT_MS = 3000

        // Same body the RN-web demo harness uses for `create-payment-method-session`.
        // The customer_id is supplied by the mock server from the
        // PM_SESSION_CUSTOMER_ID env var — keep account-specific IDs out of the repo.
        private val PAYMENT_METHOD_SESSION_BODY = JSONObject(
            """
            {
              "storage_type": "persistent",
              "keep_alive": true,
              "billing": {
                "address": { "first_name": "hellow", "last_name": "world" },
                "email": "example@example.com"
              }
            }
            """
        )
    }
}
