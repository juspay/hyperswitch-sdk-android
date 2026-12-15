package io.hyperswitch.demoapp.flows.paymentmethodmanagement

import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.buildDemoConfiguration
import io.hyperswitch.demoapp.core.dp
import io.hyperswitch.pmm.PaymentMethodManagementWidget

/**
 * Hosts the embeddable [PaymentMethodManagementWidget]: lists the customer's saved
 * payment methods and lets them add/remove cards.
 *
 * Requires a payment method session (`POST /create-payment-method-session` on the
 * demo mock server) — the returned `sdkAuthorization` authorizes every PMM API call
 * the SDK makes.
 */
class PmmWidgetActivity : PmmFlowActivity() {

    override val flowTitle = R.string.flow_pmm_widget

    private lateinit var save: MaterialButton
    private var widget: PaymentMethodManagementWidget? = null

    override fun onFlowCreated() {
        // The PMM widget renders no confirm button of its own — the merchant's
        // button triggers the save via tokenize() (web Vault SDK parity with
        // hyper.confirmTokenization()).
        save = primaryButton(getString(R.string.pmm_widget_save)) { save() }
        load()
    }

    private fun load() {
        save.isEnabled = false
        task(onError = ::load) {
            val created = createManagement().createWidget(buildDemoConfiguration())
            widget?.let(content::removeView)
            widget = created
            content.addView(created, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(16); marginEnd = dp(16); topMargin = dp(8) })
            save.isEnabled = true
        }
    }

    private fun save() {
        val current = widget ?: return
        save.isEnabled = false
        current.tokenize { result ->
            runOnUiThread { save.isEnabled = true }
            showManagementResult(result)
        }
    }
}
