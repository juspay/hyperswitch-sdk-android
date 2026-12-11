package io.hyperswitch.sdk

import android.app.Activity
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchPlatformConfiguration

/**
 * The entry point of every Hyperswitch SDK. Each SDK adds its own sessions to the
 * [HyperswitchInstance] this returns.
 */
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
        // Boots the payment sheet's host, when the app includes it, ahead of the first session.
        PaymentsRuntime.entry?.warmUp(activity)
        return HyperswitchInstance(activity, config)
    }
}
