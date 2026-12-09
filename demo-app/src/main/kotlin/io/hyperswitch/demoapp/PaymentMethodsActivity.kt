package io.hyperswitch.demoapp

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.github.kittinunf.fuel.Fuel.reset
import com.github.kittinunf.fuel.core.FuelError
import com.github.kittinunf.fuel.core.Handler
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.paymentmethods.CardFieldOptions
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.paymentmethods.PaymentMethodSessionConfiguration
import io.hyperswitch.paymentmethods.TokenizeResult
import io.hyperswitch.paymentmethods.VaultDetails
import io.hyperswitch.paymentmethods.initPaymentMethodSession
import io.hyperswitch.sdk.Hyperswitch
import org.json.JSONObject

/**
 * Payment Methods SDK demo: three card fields placed by this screen, among its own views,
 * acting as one form. The SDK only saves the card and returns a token; "Pay with this token"
 * then plays the merchant's server, which confirms a payment with it (demo server's
 * /confirm-with-token).
 */
class PaymentMethodsActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var tokenize: Button
    private lateinit var pay: Button

    private var cardForm: CardForm? = null
    private var savedToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        status = caption("Creating a payment method session…")
        tokenize = Button(this).apply {
            text = "Tokenize"
            isEnabled = false
            setOnClickListener { tokenize() }
        }
        pay = Button(this).apply {
            text = "Pay with this token (server)"
            visibility = View.GONE
            setOnClickListener { payWithToken() }
        }
        content.addView(status)
        setContentView(ScrollView(this).apply { addView(content) })

        createSession()
    }

    private fun serverUrl(): String =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL

    private fun createSession() {
        reset().post("${serverUrl()}/create-payment-method-session")
            .header("Content-Type" to "application/json")
            .body("{}")
            .responseString(object : Handler<String?> {
                override fun success(value: String?) {
                    try {
                        val json = JSONObject(value ?: "{}")
                        val publishableKey = json.getString("publishableKey")
                        val sdkAuthorization = json.getString("sdkAuthorization")
                        runOnUiThread { show(publishableKey, sdkAuthorization) }
                    } catch (e: Exception) {
                        runOnUiThread { status.text = "The server did not return a session: $value" }
                    }
                }

                override fun failure(error: FuelError) {
                    runOnUiThread { status.text = "Could not reach the demo server: ${error.message}" }
                }
            })
    }

    private fun show(publishableKey: String, sdkAuthorization: String) {
        val form = Hyperswitch.init(this, HyperswitchConfiguration(publishableKey = publishableKey))
            .initPaymentMethodSession(PaymentMethodSessionConfiguration(VaultDetails.Hyperswitch(sdkAuthorization)))
            .createCardForm()
        cardForm = form

        val number = form.cardNumberField(CardFieldOptions(placeholder = "Card number"))
        val expiry = form.cardExpiryField()
        val cvc = form.cardCvcField()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(expiry, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(cvc, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        }

        /* The labels are this screen's own views, between the SDK's fields. */
        content.removeAllViews()
        listOf(
            caption("Card details").apply { textSize = 18f; setTextColor(Color.BLACK) },
            number,
            caption("Your card is stored securely. This line belongs to the app, not the SDK."),
            row,
            tokenize,
            pay,
            status,
        ).forEach {
            content.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
        }

        form.onReady = { status.text = "Form ready." }
        form.onError = { status.text = "Form error: ${it.message}" }
        form.onChange = { state -> tokenize.isEnabled = state.isComplete && state.isValid }
    }

    private fun tokenize() {
        val form = cardForm ?: return
        tokenize.isEnabled = false
        status.text = "Tokenizing…"
        form.tokenize { result ->
            when (result) {
                is TokenizeResult.Success -> {
                    status.text = "Token: ${result.card.paymentMethodToken ?: result.card.tokens}"
                    savedToken = result.card.paymentMethodToken
                    pay.visibility = if (savedToken != null) View.VISIBLE else View.GONE
                    pay.isEnabled = savedToken != null
                }

                is TokenizeResult.Failure -> {
                    status.text = "Failed (${result.error.code}): ${result.error.message}"
                    tokenize.isEnabled = true
                }
            }
        }
    }

    /** The merchant's server's part: a payment confirmed with the saved card's token. */
    private fun payWithToken() {
        val token = savedToken ?: return
        pay.isEnabled = false
        status.text = "Paying with the token on the server…"

        reset().post("${serverUrl()}/confirm-with-token")
            .header("Content-Type" to "application/json")
            .body(JSONObject().put("paymentToken", token).toString())
            .responseString(object : Handler<String?> {
                override fun success(value: String?) {
                    val json = runCatching { JSONObject(value ?: "{}") }.getOrNull()
                    runOnUiThread {
                        val outcome = json?.optString("status").orEmpty()
                        val paymentId = json?.optString("paymentId").orEmpty()
                        status.text = if (outcome == "succeeded") {
                            "Payment $paymentId: succeeded"
                        } else {
                            pay.isEnabled = true
                            "Payment $paymentId: $outcome ${errorOf(json)}".trim()
                        }
                    }
                }

                override fun failure(error: FuelError) {
                    val body = runCatching { JSONObject(String(error.response.data)) }.getOrNull()
                    runOnUiThread {
                        pay.isEnabled = true
                        status.text = "Payment failed: ${errorOf(body).ifEmpty { error.message.orEmpty() }}"
                    }
                }
            })
    }

    private fun errorOf(json: JSONObject?): String {
        val code = json?.optString("errorCode").orEmpty().takeUnless { it == "null" }.orEmpty()
        val message = json?.optString("errorMessage").orEmpty().takeUnless { it == "null" }.orEmpty()
        return listOf(code, message).filter { it.isNotEmpty() }.joinToString(": ")
    }

    private fun caption(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.GRAY)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREFS_NAME = "HyperswitchPrefs"
        const val KEY_SERVER_URL = "server_url"
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:5252"
    }
}
