package io.hyperswitch.demoapp.flows.pmm

import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.core.DemoServer
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.ResultSheet
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.pmm.PaymentMethodManagement
import io.hyperswitch.pmm.PaymentMethodManagementConfiguration
import io.hyperswitch.pmm.initPaymentMethodManagement

abstract class PmmFlowActivity : FlowActivity() {

    protected suspend fun createManagement(): PaymentMethodManagement {
        val credentials = server.createPaymentMethodSession()
        return hyperswitch(
            publishableKey = credentials.publishableKey,
            profileId = credentials.profileId,
            // PM sessions are created against the new gateway (see .env
            // PM_SESSION_BASE_URL) — point every PMM API call there.
            commonEndpoint = DemoServer.PM_SESSION_COMMON_ENDPOINT,
        ).initPaymentMethodManagement(PaymentMethodManagementConfiguration(credentials.sdkAuthorization))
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
