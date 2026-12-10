package io.hyperswitch.sdk

import android.app.Activity
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.react.ReactNativeController

/**
 * The payment sheet's [PaymentsRuntimeEntry]. hyperswitch-sdk-android-shared finds it by name
 * (PaymentsRuntime.ENTRY_CLASS; kept by consumer-rules.pro), as iOS finds HyperswitchPaymentsRuntime.
 */
internal object HyperswitchPaymentsRuntime : PaymentsRuntimeEntry {

    override fun warmUp(activity: Activity, configuration: HyperswitchBaseConfiguration?) {
        ReactNativeController.initialize(activity.application)
        ReactNativeController.warmUp()
    }

    override suspend fun initPaymentSession(
        instance: HyperswitchInstance,
        configuration: PaymentSessionConfiguration,
    ): PaymentSession {
        val session = PaymentSession(instance.activity, instance.hsConfig, configuration)
        session.initPaymentSession(configuration)
        session.awaitReady()
        return session
    }

    override suspend fun elements(
        instance: HyperswitchInstance,
        configuration: PaymentSessionConfiguration,
    ): Elements =
        Elements(instance.activity, instance.hsConfig, configuration)
            .also { it.getPaymentSession().awaitReady() }
}
