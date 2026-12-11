package io.hyperswitch.demoapp.flows.paymentmethods

import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.core.FlowActivity
import io.hyperswitch.demoapp.core.ResultSheet
import io.hyperswitch.demoapp.core.dp
import io.hyperswitch.demoapp.core.sectionHeader
import io.hyperswitch.paymentmethods.CardFieldOptions
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.paymentmethods.PaymentMethodSessionConfiguration
import io.hyperswitch.paymentmethods.TokenizeResult
import io.hyperswitch.paymentmethods.initPaymentMethodSession

/**
 * Payment Methods SDK demo: three card fields placed by this screen, among its own views,
 * acting as one form.
 */
class CardFormActivity : FlowActivity() {

    override val flowTitle = R.string.flow_card_form

    private lateinit var fields: LinearLayout
    private lateinit var save: MaterialButton

    private var cardForm: CardForm? = null

    override fun onFlowCreated() {
        content.sectionHeader(getString(R.string.card_form_title))
        fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        content.addView(MaterialCardView(this).apply { addView(fields) }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(16); marginEnd = dp(16) })

        save = primaryButton(getString(R.string.card_form_save)) { tokenize() }
        createSession()
    }

    private fun createSession() {
        task(onError = ::createSession) {
            val credentials = server.createPaymentMethodSession()
            show(
                hyperswitch(credentials.publishableKey, profileId = null)
                    .initPaymentMethodSession(PaymentMethodSessionConfiguration(credentials.sdkAuthorization))
                    .createCardForm()
            )
        }
    }

    private fun show(form: CardForm) {
        cardForm?.close()
        cardForm = form

        val number = form.cardNumberField(CardFieldOptions(placeholder = getString(R.string.card_form_number)))
        val expiry = form.cardExpiryField()
        val cvc = form.cardCvcField()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(expiry, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(cvc, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        }

        /* The labels are this screen's own views, between the SDK's fields. */
        fields.removeAllViews()
        listOf(number, note(), row).forEach {
            fields.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) })
        }

        form.onError = { showError(it.message, ::createSession) }
        form.onChange = { state -> save.isEnabled = state.isComplete && state.isValid }
    }

    private fun note(): TextView = MaterialTextView(this).apply {
        text = getString(R.string.card_form_note)
        TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Demo_BodySmall)
        val color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
        compoundDrawablePadding = dp(8)
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_lock, 0, 0, 0)
        TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(color))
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
