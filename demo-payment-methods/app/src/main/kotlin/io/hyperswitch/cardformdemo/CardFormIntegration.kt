package io.hyperswitch.cardformdemo

import android.app.Activity
import android.graphics.Color
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchEnvironment
import io.hyperswitch.paymentmethods.CardElementType
import io.hyperswitch.paymentmethods.CardFieldOptions
import io.hyperswitch.paymentmethods.CardFieldView
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.paymentmethods.CardFormState
import io.hyperswitch.paymentmethods.ContainerStyle
import io.hyperswitch.paymentmethods.FieldStyles
import io.hyperswitch.paymentmethods.InputStyle
import io.hyperswitch.paymentmethods.PaymentMethodSessionConfiguration
import io.hyperswitch.paymentmethods.SavedCard
import io.hyperswitch.paymentmethods.TokenizeError
import io.hyperswitch.paymentmethods.TokenizeResult
import io.hyperswitch.paymentmethods.TokenizedCard
import io.hyperswitch.paymentmethods.VaultDetails
import io.hyperswitch.paymentmethods.initPaymentMethodSession
import io.hyperswitch.sdk.Hyperswitch
import org.json.JSONObject

/**
 * Everything an app writes for the Hyperswitch Card Form SDK, in the order of the guide. Copy this file. If you
 * declare the fields in a layout (section 2.6), copy `res/layout/card_fields.xml` too.
 *
 * How to use it in an Activity:
 * 1. Create it in `onCreate` with your publishable key and profile id, and set the callbacks.
 * 2. Ask your own server for a session. It answers with `vault_details` (section 1 of the guide).
 * 3. Pass `vault_details` to [showCardForm], [showCvcForm] or [bindCardForm].
 * 4. Call [tokenize] when the customer taps your save button, and send the tokens to your server.
 *
 * One session and one form save one card. For the next card start again at step 2.
 * The typed card lives only in the form, so a recreated Activity starts empty. To keep it on rotation, give the
 * Activity the `configChanges` shown in this app's `AndroidManifest.xml`.
 */
class CardFormIntegration(private val activity: Activity, publishableKey: String, profileId: String) {

    /** Enable or disable your save button. */
    var onCanSaveChange: (Boolean) -> Unit = {}

    /** The card was tokenized and the form closes. Send `card.tokens` to your server. */
    var onSuccess: (card: TokenizedCard) -> Unit = {}

    /** Show your own text, not `error.message`. With `needsNewSession` the form closes: start again at step 2. */
    var onFailure: (error: TokenizeError, needsNewSession: Boolean) -> Unit = { _, _ -> }

    /** The form could not start and is closed. Start again at step 2. */
    var onFormError: () -> Unit = {}

    /** Optional: the form's state with the card details, whenever it changes. */
    var onFormChange: (CardFormState) -> Unit = {}

    /** Optional: the name of each event, for example "CARD_NUMBER onFocus". */
    var onEvent: (String) -> Unit = {}

    // 2.2 Initialize the SDK

    val config = HyperswitchConfiguration(
        publishableKey = publishableKey,
        profileId = profileId,                        // optional; defaults to the profile in sdkAuthorization
        environment = HyperswitchEnvironment.SANDBOX, // PROD (default) | SANDBOX
    )
    private val hyperswitch = Hyperswitch.init(activity, config)

    // 2.3 Session options, and the card form of section 2.4

    lateinit var cardForm: CardForm
        private set

    private fun createCardForm(vault: JSONObject) {
        val sessionConfig = PaymentMethodSessionConfiguration(toVaultDetails(vault), appearance = appearance)
        val session = hyperswitch.initPaymentMethodSession(sessionConfig)
        cardForm = session.createCardForm()
    }

    /** Maps the session's `vault_details` to the SDK's VaultDetails (see "Vault providers" in the guide). */
    private fun toVaultDetails(vault: JSONObject): VaultDetails {
        val data = vault.getJSONObject("vault_data")
        return if (vault.getString("vault_type") == "vgs") {
            VaultDetails.Vgs(vaultId = data.getString("vault_id"), environment = data.optString("environment", null))
        } else {
            VaultDetails.Hyperswitch(sdkAuthorization = data.getString("sdk_authorization"))
        }
    }

    // 2.4 Save a card, with the fields created in code

    fun showCardForm(vault: JSONObject, container: ViewGroup) {
        createCardForm(vault)

        // Each field is a View: place it anywhere in your own layout.
        val fields = listOf(
            CardFieldView(activity, CardElementType.CARD_NUMBER, numberOptions),
            CardFieldView(activity, CardElementType.CARD_EXPIRY, fieldOptions),
            CardFieldView(activity, CardElementType.CARD_CVC, fieldOptions),
            CardFieldView(activity, CardElementType.CARDHOLDER_NAME, fieldOptions),
        )
        container.removeAllViews() // the fields of an earlier form
        for (field in fields) container.addView(field, MATCH_PARENT, WRAP_CONTENT)

        bind(*fields.toTypedArray())
    }

    // 2.5 Re-collect CVC for a saved card

    private lateinit var cvcField: CardFieldView

    /** `entry` is a card from your server's saved-card list. */
    fun showCvcForm(vault: JSONObject, entry: JSONObject, container: ViewGroup) {
        createCardForm(vault)
        cvcField = CardFieldView(activity, CardElementType.CARD_CVC, cvcOptions(entry))
        container.addView(cvcField, MATCH_PARENT, WRAP_CONTENT)
        bind(cvcField)
    }

    /** The customer picked a different saved card: the field updates in place. */
    fun changeSavedCard(entry: JSONObject) {
        cvcField.clear()
        cvcField.update(cvcOptions(entry))
    }

    private fun cvcOptions(entry: JSONObject) = CardFieldOptions(
        errorDisplay = CardFieldOptions.ErrorDisplay.INLINE,
        savedCard = SavedCard(
            paymentMethodToken = entry.getString("payment_method_token"),
            cardNetwork = entry.getJSONObject("payment_method_data").getJSONObject("card").getString("card_network"),
        ),
    )

    // 2.6 Save a card, with the fields declared in an XML layout

    /** The same views can be bound again, to the next form, once their form is closed. */
    fun bindCardForm(vault: JSONObject, number: CardFieldView, expiry: CardFieldView, cvc: CardFieldView) {
        createCardForm(vault)
        bind(number, expiry, cvc)
    }

    // 3. Events, results and errors

    private fun bind(vararg fields: CardFieldView) {
        for (field in fields) {
            field.onReady = { onEvent("${field.elementType} onReady") }
            field.onFocus = { onEvent("${field.elementType} onFocus") }
            field.onBlur = { onEvent("${field.elementType} onBlur") }
            field.onChange = { onEvent("${field.elementType} onChange") }
        }

        // A field shows nothing until it is bound to a form.
        cardForm.bind(*fields)

        cardForm.onReady = { onEvent("form onReady") }
        cardForm.onChange = { state ->
            // onChange also runs while a card is being saved, so isValid alone would enable the button too early.
            onCanSaveChange(state.isValid && cardForm.status == CardForm.Status.READY)
            onFormChange(state)
        }
        cardForm.onError = { error ->
            onEvent("${error.elementType ?: "form"} onError")
            // elementType is null when the form itself failed. Otherwise only that field did.
            if (error.elementType == null) {
                close()
                onFormError()
            }
        }
    }

    fun tokenize() {
        onCanSaveChange(false)
        cardForm.tokenize { result ->
            when (result) {
                is TokenizeResult.Success -> {
                    onSuccess(result.card)
                    close()
                }
                is TokenizeResult.Failure -> when (result.error.code) {
                    // A second call while one is running: the first one reports its own result.
                    "tokenize_in_progress" -> Unit
                    // The form is still good: the customer can correct the card or try again.
                    "validation_error", "incomplete_field_set", "sdk_not_ready" -> {
                        onCanSaveChange(true)
                        onFailure(result.error, false)
                    }
                    // Everything else, such as an expired session, needs a new session and a new form.
                    else -> {
                        onFailure(result.error, true)
                        close()
                    }
                }
            }
        }
    }

    /**
     * Clears the card; the fields disappear. The form also closes itself when its Activity is destroyed.
     * A closed form has the status ERROR, also after a success.
     */
    private fun close() {
        cardForm.close()
        onCanSaveChange(false) // close() does not call onChange
    }

    // Appearance and field styles

    private val appearance = CardForm.Appearance(
        colorsLight = CardForm.Colors(
            primary = Color.parseColor("#006DF9"),
            onComponent = Color.parseColor("#111111"),
        ),
        colorsDark = CardForm.Colors(
            primary = Color.parseColor("#66A3FF"),
            component = Color.parseColor("#1E1E1E"),
            componentBorder = Color.parseColor("#444444"),
            onComponent = Color.parseColor("#F5F5F5"),
            placeholderText = Color.parseColor("#9E9E9E"),
        ),
        shapes = CardForm.Shapes(cornerRadiusDp = 8f, inputHeight = 44f),
        labels = CardFieldOptions.LabelBehavior.FLOATING,
        fields = mapOf(
            CardElementType.CARD_CVC to FieldStyles(
                container = ContainerStyle(borderRadius = 16f),
            ),
        ),
    )

    private val numberOptions = CardFieldOptions(
        placeholder = "1234 5678 9012 3456",
        errorDisplay = CardFieldOptions.ErrorDisplay.INLINE,
        styles = FieldStyles(
            container = ContainerStyle(borderWidth = 2f, borderRadius = 8f),
            input = InputStyle(textSize = 16f),
        ),
    )

    private val fieldOptions = CardFieldOptions(errorDisplay = CardFieldOptions.ErrorDisplay.INLINE)
}
