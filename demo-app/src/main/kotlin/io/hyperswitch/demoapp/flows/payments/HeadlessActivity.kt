package io.hyperswitch.demoapp.flows.payments

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.google.android.gms.wallet.button.ButtonOptions
import com.google.android.gms.wallet.button.PayButton
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textview.MaterialTextView
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.buildCvcConfiguration
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.OrderSummary
import io.hyperswitch.demoapp.core.PaymentIntent
import io.hyperswitch.demoapp.core.Row
import io.hyperswitch.demoapp.core.dp
import io.hyperswitch.demoapp.core.row
import io.hyperswitch.demoapp.core.rowGroup
import io.hyperswitch.demoapp.core.sectionHeader
import io.hyperswitch.demoapp.logLifecycleEvent
import io.hyperswitch.demoapp.logPaymentEvent
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.paymentsession.PMError
import io.hyperswitch.paymentsession.PaymentMethod
import io.hyperswitch.paymentsession.PaymentSessionHandler
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.sdk.Elements
import io.hyperswitch.sdk.HyperswitchBoundElement
import io.hyperswitch.view.CVCWidget
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class HeadlessActivity : FlowActivity() {

    override val flowTitle = R.string.flow_headless

    private enum class Choice { LastUsed, Default }

    private lateinit var summary: OrderSummary
    private lateinit var walletsHeader: TextView
    private lateinit var googlePay: PayButton
    private lateinit var method: Row
    private lateinit var cvcLabel: TextView
    private lateinit var cvcWidget: CVCWidget
    private lateinit var allMethods: LinearLayout
    private lateinit var pay: MaterialButton

    private var choice = Choice.LastUsed
    private var intent: PaymentIntent? = null
    private var elements: Elements? = null
    private var cvcBound: HyperswitchBoundElement? = null
    private var handler: PaymentSessionHandler? = null
    private var selected: PaymentMethod? = null

    override fun onFlowCreated() {
        summary = OrderSummary(content)

        walletsHeader = content.sectionHeader(getString(R.string.widget_wallets)).apply { isVisible = false }
        googlePay = PayButton(this).apply { isVisible = false }
        content.addView(googlePay, inset())

        content.sectionHeader(getString(R.string.headless_saved_method))
        content.addView(choiceToggle(), inset())

        val card = content.rowGroup()
        (card.parent as View).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = dp(12) }
        method = card.row()
        cvcLabel = MaterialTextView(this).apply {
            setTextAppearance(R.style.TextAppearance_Demo_LabelLarge)
            text = getString(R.string.headless_cvc)
            updatePadding(left = dp(16), right = dp(16))
        }
        cvcWidget = CVCWidget(this).apply {
            onChange(::logPaymentEvent)
            onReady { logLifecycleEvent("cvc widget", "ready") }
            onFocus { logLifecycleEvent("cvc widget", "focus") }
            onBlur { logLifecycleEvent("cvc widget", "blur") }
        }
        card.addView(cvcLabel)
        card.addView(FrameLayout(this).apply {
            updatePadding(left = dp(16), right = dp(16), bottom = dp(16))
            addView(cvcWidget, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(64)))
        })
        showCvc(false)

        content.sectionHeader(getString(R.string.headless_all_methods))
        allMethods = content.rowGroup()

        pay = primaryButton(getString(R.string.pay)) { pay() }
        load()
    }

    private fun choiceToggle() = MaterialButtonToggleGroup(this).apply {
        isSingleSelection = true
        isSelectionRequired = true
        val lastUsed = toggleButton(R.string.headless_last_used)
        val default = toggleButton(R.string.headless_default)
        listOf(lastUsed, default).forEach {
            addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        check(lastUsed.id)
        addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            choice = if (id == lastUsed.id) Choice.LastUsed else Choice.Default
            renderSelected()
        }
    }

    private fun MaterialButtonToggleGroup.toggleButton(label: Int) =
        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            text = context.getString(label)
        }

    private fun inset() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { marginStart = dp(16); marginEnd = dp(16) }

    private fun load() {
        pay.isEnabled = false
        task(onError = ::load) {
            val created = server.createPaymentIntent()
            cvcBound?.let { bound ->
                elements?.unbind(bound)
                bound.destroy()
            }
            elements?.close()

            val session = hyperswitch(created.publishableKey, created.profileId)
                .elements(PaymentSessionConfiguration(created.sdkAuthorization))
            elements = session
            cvcBound = session.bind(cvcWidget, buildCvcConfiguration())
            handler = session.getPaymentSession().getCustomerSavedPaymentMethods()
            intent = created
            summary.show(created)
            pay.text = getString(R.string.pay_amount, created.amount.format())
            renderSelected()
            renderAll()
            refreshGooglePay(session)
        }
    }

    private suspend fun refreshGooglePay(elements: Elements) {
        val available = elements.canMakePayment() && elements.isGooglePaySupported()
        walletsHeader.isVisible = available
        googlePay.isVisible = available
        if (!available) return
        googlePay.initialize(
            ButtonOptions.newBuilder()
                .setAllowedPaymentMethods(elements.googlePayAllowedPaymentMethods)
                .setCornerRadius(dp(12))
                .build()
        )
        googlePay.setOnClickListener {
            task(showProgress = false) { showPaymentResult(elements.launchGooglePay(), intent?.amount, ::load) }
        }
    }

    private fun renderSelected() {
        val current = handler ?: return
        val result = when (choice) {
            Choice.LastUsed -> current.getCustomerLastUsedPaymentMethodData()
            Choice.Default -> current.getCustomerDefaultSavedPaymentMethodData()
        }
        result.fold(
            onSuccess = { found ->
                selected = found
                method.bind(title(found), detail(found), icon(found), tags(found))
                showCvc(found.requiresCvv)
                pay.isEnabled = true
            },
            onFailure = { error ->
                selected = null
                method.bind(
                    getString(R.string.headless_no_method),
                    (error as? PMError)?.message,
                    R.drawable.ic_credit_card,
                )
                showCvc(false)
                pay.isEnabled = false
            },
        )
    }

    private fun renderAll() {
        allMethods.removeAllViews()
        val methods = handler?.getCustomerSavedPaymentMethodData()?.getOrNull().orEmpty()
            .distinctBy { it.paymentMethodId.ifEmpty { it.paymentToken } }
        if (methods.isEmpty()) {
            allMethods.row().bind(getString(R.string.headless_none_saved), null, R.drawable.ic_wallet)
            return
        }
        methods.forEach { allMethods.row().bind(title(it), detail(it), icon(it), tags(it)) }
    }

    private fun showCvc(visible: Boolean) {
        cvcLabel.isVisible = visible
        (cvcWidget.parent as View).isVisible = visible
    }

    private fun pay() {
        val current = handler ?: return
        val method = selected ?: return
        pay.isEnabled = false
        task {
            try {
                val result = if (method.requiresCvv) {
                    when (choice) {
                        Choice.LastUsed -> current.confirmWithCustomerLastUsedPaymentMethod(cvcWidget)
                        Choice.Default -> current.confirmWithCustomerDefaultPaymentMethod(cvcWidget)
                    }
                } else {
                    suspendCancellableCoroutine<PaymentResult> { continuation ->
                        val onResult: (PaymentResult) -> Unit = { continuation.resume(it) }
                        when (choice) {
                            Choice.LastUsed -> current.confirmWithCustomerLastUsedPaymentMethod(resultHandler = onResult)
                            Choice.Default -> current.confirmWithCustomerDefaultPaymentMethod(resultHandler = onResult)
                        }
                    }
                }
                showPaymentResult(result, intent?.amount, ::load)
            } finally {
                pay.isEnabled = selected != null
            }
        }
    }

    private fun title(method: PaymentMethod): String =
        method.card?.let { card ->
            "${card.cardNetwork.ifEmpty { card.scheme }.ifEmpty { "Card" }} •••• ${card.last4Digits}"
        } ?: method.paymentMethodType.ifEmpty { method.paymentMethod.toStringValue() }

    private fun detail(method: PaymentMethod): String =
        method.card?.let { card ->
            listOf(
                card.expiryMonth.takeIf { it.isNotEmpty() }?.let { "Expires $it/${card.expiryYear.takeLast(2)}" },
                card.nickName.takeIf { it.isNotEmpty() },
            ).filterNotNull().joinToString(" · ")
        } ?: method.paymentMethodIssuer

    private fun tags(method: PaymentMethod): String? = listOfNotNull(
        getString(R.string.headless_default).takeIf { method.defaultPaymentMethodSet },
        getString(R.string.headless_requires_cvc).takeIf { method.requiresCvv },
    ).joinToString(" · ").ifEmpty { null }

    private fun icon(method: PaymentMethod): Int =
        if (method.card != null) R.drawable.ic_credit_card else R.drawable.ic_wallet

    override fun onDestroy() {
        elements?.close()
        super.onDestroy()
    }
}
