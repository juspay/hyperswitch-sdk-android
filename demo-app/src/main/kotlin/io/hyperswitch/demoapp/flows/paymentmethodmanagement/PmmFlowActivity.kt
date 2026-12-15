package io.hyperswitch.demoapp.flows.paymentmethodmanagement

import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.ResultSheet
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.pmm.PaymentMethodManagement
import io.hyperswitch.pmm.PaymentMethodManagementConfiguration
import io.hyperswitch.pmm.initPaymentMethodManagement
import io.hyperswitch.sdk.Hyperswitch

abstract class PmmFlowActivity : FlowActivity() {

    protected suspend fun createManagement(): PaymentMethodManagement {
        val credentials = server.createPaymentMethodSession()
        return Hyperswitch.init(this, configuration(
            publishableKey = credentials.publishableKey,
            profileId = credentials.profileId,
        )).initPaymentMethodManagement(PaymentMethodManagementConfiguration(credentials.sdkAuthorization))
    }

    protected fun showManagementResult(result: PaymentResult) = runOnUiThread {
        when (result) {
            is PaymentResult.Completed -> ResultSheet.of(this, ResultSheet.Outcome.Success).show(
                title = getString(R.string.result_pmm_completed),
                message = result.data,
                details = "status: completed\ndata: ${result.data}",
            )
            is PaymentResult.Canceled -> ResultSheet.of(this, ResultSheet.Outcome.Neutral).show(
                title = getString(R.string.result_pmm_closed),
                message = "",
                details = "status: canceled\ndata: ${result.data}",
            )
            is PaymentResult.Failed -> ResultSheet.of(this, ResultSheet.Outcome.Failure).show(
                title = getString(R.string.result_pmm_failed),
                message = result.throwable.message.orEmpty(),
                details = "status: failed\nmessage: ${result.throwable.message}",
            )
        }
    }
}
