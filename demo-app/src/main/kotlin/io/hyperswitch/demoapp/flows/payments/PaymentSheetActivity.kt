package io.hyperswitch.demoapp.flows.payments

import com.google.android.material.button.MaterialButton
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.buildDemoConfiguration
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.logPaymentEvent
import io.hyperswitch.demoapp.core.OrderSummary
import io.hyperswitch.demoapp.core.PaymentIntent
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.sdk.PaymentSession
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class PaymentSheetActivity : FlowActivity() {

    override val flowTitle = R.string.flow_sheet

    private lateinit var summary: OrderSummary
    private lateinit var pay: MaterialButton

    private var intent: PaymentIntent? = null
    private var session: PaymentSession? = null
    private var netceteraApiKey: String? = null

    override fun onFlowCreated() {
        summary = OrderSummary(content)
        pay = primaryButton(getString(R.string.pay)) { pay() }
        load()
    }

    private fun load() {
        pay.isEnabled = false
        task(onError = ::load) {
            val (created, netcetera) = coroutineScope {
                val key = async { server.netceteraApiKey() }
                server.createPaymentIntent() to key.await()
            }
            session?.close()
            session = hyperswitch(created.publishableKey, created.profileId)
                .initPaymentSession(PaymentSessionConfiguration(created.sdkAuthorization))
            intent = created
            netceteraApiKey = netcetera
            summary.show(created)
            pay.text = getString(R.string.pay_amount, created.amount.format())
            pay.isEnabled = true
        }
    }

    private fun pay() {
        val current = session ?: return
        pay.isEnabled = false
        task(showProgress = false) {
            try {
                val result = current.presentPaymentSheet(
                    buildDemoConfiguration(netceteraApiKey),
                    onChange = ::logPaymentEvent,
                )
                showPaymentResult(result, intent?.amount, ::load)
            } finally {
                pay.isEnabled = true
            }
        }
    }

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }
}
