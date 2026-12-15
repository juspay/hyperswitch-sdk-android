package io.hyperswitch.demoapp.flows.paymentmethods

import android.view.LayoutInflater
import com.google.android.material.button.MaterialButton
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.ResultSheet
import io.hyperswitch.demoapp.core.sectionHeader
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchEnvironment
import io.hyperswitch.paymentmethods.CardFieldView
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.paymentmethods.PaymentMethodSessionConfiguration
import io.hyperswitch.paymentmethods.TokenizeResult
import io.hyperswitch.paymentmethods.VaultDetails
import io.hyperswitch.paymentmethods.initPaymentMethodSession
import io.hyperswitch.sdk.Hyperswitch

/**
 * Payment Methods SDK demo: three card fields placed by this screen, among its own views,
 * acting as one form.
 */
class CardFormActivity : FlowActivity() {

    override val flowTitle = R.string.flow_card_form

    private lateinit var number: CardFieldView
    private lateinit var expiry: CardFieldView
    private lateinit var cvc: CardFieldView
    private lateinit var save: MaterialButton

    private var cardForm: CardForm? = null

    override fun onFlowCreated() {
        content.sectionHeader(getString(R.string.card_form_title))
        val card = LayoutInflater.from(this).inflate(R.layout.view_card_form, content, false)
        content.addView(card)
        number = card.findViewById(R.id.card_number)
        expiry = card.findViewById(R.id.card_expiry)
        cvc = card.findViewById(R.id.card_cvc)

        save = primaryButton(getString(R.string.card_form_save)) { tokenize() }
        createSession()
    }

    private fun createSession() {
        task(onError = ::createSession) {
            val credentials = server.createPaymentMethodSession()
            show(
                Hyperswitch
                    .init(this, HyperswitchConfiguration(publishableKey = credentials.publishableKey, environment = HyperswitchEnvironment.SANDBOX))
                    .initPaymentMethodSession(
                        PaymentMethodSessionConfiguration(
                            vaultDetails = VaultDetails.Hyperswitch(credentials.sdkAuthorization, HyperswitchEnvironment.SANDBOX),
                        )
                    )
                    .createCardForm()
            )
        }
    }

    private fun show(form: CardForm) {
        cardForm?.close()
        cardForm = form

        form.bind(number, expiry, cvc)

        form.onError = { showError(it.message, ::createSession) }
        form.onChange = { state -> save.isEnabled = state.isComplete && state.isValid }
    }

    private fun tokenize() {
        val form = cardForm ?: return
        save.isEnabled = false
        task {
            when (val result = form.tokenize()) {
                is TokenizeResult.Success -> {
                    val card = result.card
                    ResultSheet.of(this, ResultSheet.Outcome.Success).show(
                        title = getString(R.string.result_saved),
                        message = listOfNotNull(card.card?.brand, card.card?.last4?.let { "•••• $it" })
                            .joinToString(" "),
                        details = buildString {
                            append("payment_method_token: ${card.paymentMethodToken}")
                            card.vaultType?.let { append("\nvault: $it") }
                            card.tokens.filterKeys { it != "payment_method_token" }
                                .forEach { (name, value) -> append("\n$name: $value") }
                        },
                        action = ResultSheet.Action(getString(R.string.done), ::createSession),
                    )
                }
                is TokenizeResult.Failure -> {
                    ResultSheet.of(this, ResultSheet.Outcome.Failure).show(
                        title = getString(R.string.result_save_failed),
                        message = result.error.message,
                        details = "kind: ${result.error.kind}\ncode: ${result.error.code}\nmessage: ${result.error.message}",
                    )
                    save.isEnabled = true
                }
            }
        }
    }

    override fun onDestroy() {
        cardForm?.close()
        super.onDestroy()
    }
}
