package io.hyperswitch.sdk

import android.app.Activity
import androidx.annotation.RestrictTo
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A configured SDK instance. Sessions and elements created from it share the one React
 * host; the instance itself holds no runtime state beyond the configuration.
 *
 * Payment sessions and elements are the payment sheet's (hyperswitch-sdk-android), reached
 * through [PaymentsRuntime]; each other SDK reads [activity] and [hsConfig] from here.
 */
class HyperswitchInstance internal constructor(
    /** For the SDK's own libraries. */
    @get:RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
    val activity: Activity,
    /** For the SDK's own libraries. */
    @get:RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
    val hsConfig: HyperswitchBaseConfiguration?,
) {

    /** Resolves once the session's prefetch surface is running under these credentials. */
    @JvmSynthetic
    suspend fun initPaymentSession(config: PaymentSessionConfiguration): PaymentSession =
        PaymentsRuntime.require().initPaymentSession(this, config)

    fun initPaymentSession(
        config: PaymentSessionConfiguration,
        onResult: (PaymentSession) -> Unit,
    ) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            val session = initPaymentSession(config)
            withContext(Dispatchers.Main) { onResult(session) }
        }
    }

    @JvmSynthetic
    suspend fun elements(config: PaymentSessionConfiguration): Elements =
        PaymentsRuntime.require().elements(this, config)

    fun elements(config: PaymentSessionConfiguration, onResult: (Elements) -> Unit) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            val elements = elements(config)
            withContext(Dispatchers.Main) { onResult(elements) }
        }
    }
}
