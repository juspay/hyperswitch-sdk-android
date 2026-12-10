package io.hyperswitch.sdk

import android.app.Activity
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchPlatformConfiguration

object Hyperswitch {

    fun init(
        activity: Activity,
        config: HyperswitchConfiguration,
    ): HyperswitchInstance = init(activity, config as HyperswitchBaseConfiguration)

    fun init(
        activity: Activity
    ): HyperswitchInstance = init(activity, config = null)

    fun init(
        activity: Activity,
        config: HyperswitchPlatformConfiguration,
    ): HyperswitchInstance = init(activity, config as HyperswitchBaseConfiguration)

    private fun init(
        activity: Activity,
        config: HyperswitchBaseConfiguration?,
    ): HyperswitchInstance {
        // With the payment sheet in the app, boot its host now so the first initPaymentSession does
        // not wait for bundle evaluation. The other SDKs start their own hosts when first used.
        PaymentsRuntime.entryForWarmUp()?.warmUp(activity, config)
        return HyperswitchInstance(activity, config)
    }
}
