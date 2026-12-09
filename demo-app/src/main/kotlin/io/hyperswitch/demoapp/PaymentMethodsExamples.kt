package io.hyperswitch.demoapp

/*
 * The Kotlin samples of the Android Payment Methods SDK pages ("REST API integration" and
 * "Customization"), copied as written, with only the scaffolding they assume around them
 * (an Activity, `container`, `saveButton`, `showError`, a saved-card `entry`). If this file
 * stops compiling, the SDK and its documentation have drifted apart. Not shown anywhere.
 */

import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchEnvironment
import io.hyperswitch.paymentmethods.Appearance
import io.hyperswitch.paymentmethods.CardElementType
import io.hyperswitch.paymentmethods.CardFieldOptions
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.paymentmethods.ContainerStyle
import io.hyperswitch.paymentmethods.FieldStyles
import io.hyperswitch.paymentmethods.InputStyle
import io.hyperswitch.paymentmethods.PaymentMethodSession
import io.hyperswitch.paymentmethods.PaymentMethodSessionConfiguration
import io.hyperswitch.paymentmethods.SavedCard
import io.hyperswitch.paymentmethods.TokenizeResult
import io.hyperswitch.paymentmethods.VaultDetails
import io.hyperswitch.paymentmethods.initPaymentMethodSession
import io.hyperswitch.sdk.Hyperswitch
import io.hyperswitch.sdk.HyperswitchInstance
import org.json.JSONObject

// Section 2.4: maps the session's vault_details to the SDK's VaultDetails (see "Vault providers")
fun toVaultDetails(vault: JSONObject): VaultDetails {
    val data = vault.getJSONObject("vault_data")
    return if (vault.getString("vault_type") == "vgs") {
        VaultDetails.Vgs(vaultId = data.getString("vault_id"), environment = data.optString("environment").ifEmpty { null })
    } else {
        VaultDetails.Hyperswitch(sdkAuthorization = data.getString("sdk_authorization"))
    }
}

private class SavedCardEntry(val paymentMethodToken: String, val cardNetwork: String?)

private class DocsSaveCardActivity : AppCompatActivity() {

    private lateinit var hyperswitch: HyperswitchInstance
    private lateinit var container: LinearLayout
    private lateinit var saveButton: Button
    private fun showError(message: String) = Unit
    private fun setActiveField(type: CardElementType?) = Unit
    private fun setValid(valid: Boolean) = Unit

    // Section 2.2
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = HyperswitchConfiguration(
            publishableKey = "YOUR_PUBLISHABLE_KEY",
            profileId = "YOUR_PROFILE_ID",                 // optional; defaults to the profile in sdkAuthorization
            environment = HyperswitchEnvironment.SANDBOX, // PROD (default) | SANDBOX | INTEG
        )
        hyperswitch = Hyperswitch.init(this, config)
    }

    // Section 2.4
    private lateinit var cardForm: CardForm

    // vaultDetails = toVaultDetails(vault_details from your server)
    private fun showCardForm(vaultDetails: VaultDetails) {
        val sessionConfig = PaymentMethodSessionConfiguration(vaultDetails)
        val session = hyperswitch.initPaymentMethodSession(sessionConfig)

        cardForm = session.createCardForm()

        // Each field is a View: place it anywhere in your own layout.
        val fields = listOf(
            cardForm.cardNumberField(),
            cardForm.cardExpiryField(),
            cardForm.cardCvcField(),
            cardForm.cardholderNameField(),
        )
        for (field in fields) container.addView(field, MATCH_PARENT, WRAP_CONTENT)

        cardForm.onChange = { state ->
            saveButton.isEnabled = state.isComplete && state.isValid
        }
        cardForm.onError = { error -> showError(error.message) }
    }

    private fun onSaveClicked() {
        cardForm.tokenize { result ->
            when (result) {
                is TokenizeResult.Success -> {
                    // result.card.tokens: the vault's tokens; send to your server
                    // result.card.card: bin, last4, brand, expiry when reported by the vault
                    val tokens: Map<String, String> = result.card.tokens
                    val last4: String? = result.card.card?.last4
                }
                is TokenizeResult.Failure -> {
                    // result.error: kind, code, message
                    val kind: io.hyperswitch.paymentmethods.TokenizeError.Kind = result.error.kind
                }
            }
        }
    }

    // Section 2.5
    private fun collectCvc(session: PaymentMethodSession, entry: SavedCardEntry) {
        // session: a PaymentMethodSession, created as in section 2.4
        // entry: a saved card from your server's saved-card list (section 1)
        val cvcForm = session.createCardForm()
        val cvcField = cvcForm.cardCvcField(
            CardFieldOptions(
                savedCard = SavedCard(
                    paymentMethodToken = entry.paymentMethodToken, // payment_method_token
                    cardNetwork = entry.cardNetwork,               // payment_method_data.card.card_network
                ),
            ),
        )
        container.addView(cvcField, MATCH_PARENT, WRAP_CONTENT)

        cvcForm.tokenize { result ->
            if (result is TokenizeResult.Success) {
                // result.card.tokens    — the vault's tokens for the CVC
                // result.card.savedCard — the saved card passed in options
                val saved: SavedCard? = result.card.savedCard
            }
        }

        // API reference: CardFieldView.update(options)
        cvcField.update(CardFieldOptions(savedCard = SavedCard(paymentMethodToken = entry.paymentMethodToken)))
    }

    // Section 2.6: fields declared in a layout
    private fun bindLayout(session: PaymentMethodSession) {
        setContentView(R.layout.docs_card_fields)
        cardForm = session.createCardForm()
        cardForm.bind(
            findViewById(R.id.cardNumber),
            findViewById(R.id.cardExpiry),
            findViewById(R.id.cardCvc),
        )
    }

    // Appearance
    private fun appearance(vaultDetails: VaultDetails) {
        val appearance = Appearance(
            variables = Appearance.Variables(
                colorPrimary = Color.parseColor("#006DF9"),
                colorText = Color.parseColor("#111111"),
                borderRadius = 8f,
                inputFieldHeight = 44f,
            ),
            labels = CardFieldOptions.LabelBehavior.FLOATING,
            fields = mapOf(
                CardElementType.CARD_CVC to FieldStyles(
                    container = ContainerStyle(borderColor = Color.parseColor("#CCCCCC")),
                ),
            ),
        )
        val sessionConfig = PaymentMethodSessionConfiguration(vaultDetails, appearance = appearance)

        val number = cardForm.cardNumberField(
            CardFieldOptions(
                placeholder = "1234 5678 9012 3456",
                styles = FieldStyles(
                    container = ContainerStyle(borderWidth = 1f, borderColor = Color.parseColor("#CCCCCC"), borderRadius = 8f),
                    input = InputStyle(textColor = Color.parseColor("#111111"), textSize = 16f),
                ),
            ),
        )
    }

    // API reference: the members it lists, each used once.
    private suspend fun reference(session: PaymentMethodSession) {
        val form = session.createCardForm(
            CardForm.Configuration(appearance = Appearance(), unstyled = false, readyTimeoutMs = 5_000),
        )
        val status: CardForm.Status = form.status
        val ready: Boolean = form.isReady
        form.onReady = { }
        val result: TokenizeResult = form.tokenize()
        form.tokenize(mapOf("routeId" to "r_1")) { }
        form.close()
        PaymentMethodSessionConfiguration(
            VaultDetails.Vgs(vaultId = "tnt", environment = "sandbox", routeId = "r", cname = "c"),
            locale = "fr",
        )
        PaymentMethodSessionConfiguration(VaultDetails.Hyperswitch(sdkAuthorization = "x", environment = HyperswitchEnvironment.SANDBOX))
        CardFieldOptions(cardBrandIcon = CardFieldOptions.CardBrandIcon.ANIMATED, cvcIcon = CardFieldOptions.CvcIcon.HIDDEN)
    }

    // Customization: field events
    private fun fieldEvents() {
        val number = cardForm.cardNumberField()
        number.onReady = { /* number.elementType == CardElementType.CARD_NUMBER */ }
        number.onFocus = { setActiveField(number.elementType) }
        number.onBlur = { setActiveField(null) }
        number.onChange = { state -> setValid(state.isValid) }
        // state: CardFieldState(elementType, isEmpty, isComplete, isValid, isTouched, brand, error)
        number.focus(); number.blur(); number.clear()
        val now = number.state

        cardForm.onReady = { /* the fields accept input and tokenize can run */ }
        cardForm.onChange = { state ->
            saveButton.isEnabled = state.isComplete && state.isValid
            // state.card   — card details, see below
            // state.fields — latest CardFieldState for each field on screen, by CardElementType
            val expiry: String? = state.card.formattedExpiry
            val numberDone: Boolean = state.card.isCardNumberComplete && state.card.isCardNumberValid
            val rest: Boolean = state.card.isCvcComplete && state.card.isExpiryComplete && state.card.isExpiryValid
        }
    }
}
