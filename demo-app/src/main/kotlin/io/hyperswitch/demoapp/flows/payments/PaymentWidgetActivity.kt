package io.hyperswitch.demoapp.flows.payments

import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.buildDemoConfiguration
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.Money
import io.hyperswitch.demoapp.core.OrderSummary
import io.hyperswitch.demoapp.core.PaymentIntent
import io.hyperswitch.demoapp.core.dp
import io.hyperswitch.demoapp.core.sectionHeader
import io.hyperswitch.demoapp.logLifecycleEvent
import io.hyperswitch.demoapp.logPaymentEvent
import io.hyperswitch.model.ElementsUpdateResult
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.sdk.Elements
import io.hyperswitch.sdk.HyperswitchBoundElement
import io.hyperswitch.view.PaymentElement

class PaymentWidgetActivity : FlowActivity() {

    override val flowTitle = R.string.flow_widget

    private lateinit var summary: OrderSummary
    private lateinit var paymentElement: PaymentElement
    private lateinit var pay: MaterialButton
    private lateinit var changeAmount: MaterialButton

    private var intent: PaymentIntent? = null
    private var amount: Money? = null
    private var elements: Elements? = null
    private var paymentElementBound: HyperswitchBoundElement? = null

    override fun onFlowCreated() {
        summary = OrderSummary(content)

        content.sectionHeader(getString(R.string.widget_payment_element))
        paymentElement = PaymentElement(this).apply {
            // Events live on the view, so they outlast a reload's new binding.
            onChange(::logPaymentEvent)
            onReady { logLifecycleEvent("payment element", "ready") }
            onFocus { logLifecycleEvent("payment element", "focus") }
            onBlur { logLifecycleEvent("payment element", "blur") }
        }
        content.addView(
            MaterialCardView(this, null, com.google.android.material.R.attr.materialCardViewOutlinedStyle).apply {
                setCardBackgroundColor(
                    MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLowest)
                )
                addView(paymentElement)
            },
            margins(),
        )

        pay = primaryButton(getString(R.string.pay)) { pay() }
        changeAmount = secondaryButton(getString(R.string.update_amount, UPDATED_AMOUNT.format())) { updateIntent() }
        changeAmount.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp(8) }

        load()
    }

    private fun margins() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { marginStart = dp(16); marginEnd = dp(16) }

    private fun load() {
        setActionsEnabled(false)
        task(onError = ::load) {
            val created = server.createPaymentIntent()
            val instance = hyperswitch(created.publishableKey, created.profileId)

            // A reload is a new session: destroy the previous bindings before binding again.
            paymentElementBound?.let { bound ->
                elements?.unbind(bound)
                bound.destroy()
            }
            // The session being replaced is closed, or its surfaces stay on the React host for
            // as long as this activity lives.
            elements?.close()

            // All bindings share one Elements session — initialise once, bind sequentially.
            val session = instance.elements(PaymentSessionConfiguration(created.sdkAuthorization))
            elements = session
            paymentElementBound = session.bind(paymentElement, buildDemoConfiguration()).apply {
                onPaymentResult { result -> showPaymentResult(result, amount, ::load) }
            }

            intent = created
            showAmount(created.amount)
            summary.show(created)
            changeAmount.isVisible = true
            setActionsEnabled(true)
        }
    }

    private fun pay() {
        val bound = paymentElementBound ?: return
        setActionsEnabled(false)
        task(showProgress = false) {
            try {
                showPaymentResult(bound.confirmPayment(), amount, ::load)
            } finally {
                setActionsEnabled(true)
            }
        }
    }

    private fun updateIntent() {
        val current = elements ?: return
        val paymentId = intent?.paymentId ?: return
        setActionsEnabled(false)
        task {
            try {
                when (val result = current.updateIntent {
                    PaymentSessionConfiguration(server.updatePaymentIntent(paymentId, UPDATED_AMOUNT))
                }) {
                    is ElementsUpdateResult.Success -> {
                        showAmount(UPDATED_AMOUNT)
                        changeAmount.isVisible = false
                    }
                    is ElementsUpdateResult.TotalFailure ->
                        showError(result.cause.message ?: getString(R.string.result_failed))
                    is ElementsUpdateResult.PartialFailure ->
                        showError("${result.failed.size} element(s) did not update")
                }
            } finally {
                setActionsEnabled(true)
            }
        }
    }

    private fun showAmount(money: Money) {
        amount = money
        summary.show(money)
        pay.text = getString(R.string.pay_amount, money.format())
    }

    private fun setActionsEnabled(enabled: Boolean) {
        pay.isEnabled = enabled
        changeAmount.isEnabled = enabled
    }

    override fun onDestroy() {
        elements?.close()
        super.onDestroy()
    }

    private companion object {
        val UPDATED_AMOUNT = Money(2999, "HKD")
    }
}
