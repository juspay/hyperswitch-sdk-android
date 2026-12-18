package io.hyperswitch.sdk

import android.app.Activity
import io.hyperswitch.BuildConfig
import io.hyperswitch.logs.HSLog
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentsession.DefaultPaymentSessionLauncher
import io.hyperswitch.paymentsession.LaunchOptions
import io.hyperswitch.paymentsession.PaymentSessionLauncher
import io.hyperswitch.react.ReactNativeController

/** The payment sheet's [PaymentsRuntimeEntry], found by name (kept by consumer-rules.pro). */
internal object HyperswitchPaymentsRuntime : PaymentsRuntimeEntry {

    override fun warmUp(activity: Activity) {
        HSLog.LogBuilder.logSdkInitialised(
            activity.packageName,
            BuildConfig.VERSION_NAME,
            LaunchOptions.sessionId,
        )
        ReactNativeController.initialize(activity.application)
        ReactNativeController.warmUp()
    }

    override fun sessionLauncher(
        activity: Activity,
        configuration: HyperswitchBaseConfiguration?,
    ): PaymentSessionLauncher = DefaultPaymentSessionLauncher(activity, configuration)
}
