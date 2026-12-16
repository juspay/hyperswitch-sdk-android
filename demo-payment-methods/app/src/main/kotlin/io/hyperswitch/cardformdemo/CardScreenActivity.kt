package io.hyperswitch.cardformdemo

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.CircularProgressIndicatorSpec
import com.google.android.material.progressindicator.IndeterminateDrawable
import io.hyperswitch.paymentmethods.TokenizedCard
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

/**
 * The demo's own part of a card screen: the layout, the call to the demo server and what the customer reads.
 * The SDK code is in [CardFormIntegration].
 */
abstract class CardScreenActivity(
    @StringRes private val title: Int,
    @StringRes private val description: Int,
    @StringRes private val action: Int = R.string.save,
) : AppCompatActivity(R.layout.activity_card_screen) {

    protected lateinit var integration: CardFormIntegration
        private set
    protected val container: ViewGroup by lazy { findViewById(R.id.container) }
    private val saveButton: MaterialButton by lazy { findViewById(R.id.saveButton) }
    private val whatHappened by lazy { WhatHappened(findViewById(R.id.steps), integration) }
    private val formCard: View by lazy { findViewById(R.id.formCard) }
    private val resultCard: MaterialCardView by lazy { findViewById(R.id.resultCard) }

    /** The demo server route that creates this screen's session. */
    protected abstract val sessionRoute: String

    /** Shows the card form for the server's reply. */
    protected abstract fun showForm(reply: JSONObject)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        padForSystemBars()
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        toolbar.setTitle(title)
        toolbar.setNavigationOnClickListener { finish() }
        findViewById<TextView>(R.id.description).setText(description)
        findViewById<MaterialButton>(R.id.restartButton).setOnClickListener { startSession() }
        setSaving(false)

        integration = CardFormIntegration(this, BuildConfig.PUBLISHABLE_KEY, BuildConfig.PROFILE_ID)
        integration.onCanSaveChange = { saveButton.isEnabled = it }
        integration.onEvent = whatHappened::event
        integration.onFormChange = whatHappened::formChanged
        integration.onFormError = { showFailure(R.string.server_unreachable) }
        integration.onSuccess = { card ->
            // A real app sends card.tokens to its server here. This demo stops at the token.
            setSaving(false)
            whatHappened.tokenized(card)
            showSuccess(card)
        }
        integration.onFailure = { error, needsNewSession ->
            setSaving(false)
            whatHappened.tokenizeFailed(error)
            val text = when {
                !needsNewSession -> R.string.check_card
                error.code == "unknown_outcome" -> R.string.unknown_outcome
                else -> R.string.not_saved
            }
            showFailure(text, error.code, canRestart = needsNewSession)
        }
        saveButton.setOnClickListener {
            setSaving(true)
            integration.tokenize()
        }
        startSession()
    }

    private fun startSession() {
        formCard.isVisible = true
        resultCard.isVisible = false
        findViewById<View>(R.id.loading).isVisible = true
        whatHappened.reset()
        lifecycleScope.launch {
            val call = DemoServer.call("POST", sessionRoute)
            findViewById<View>(R.id.loading).isVisible = false
            whatHappened.appToServer(call)
            val body = call.body
            try {
                if (call.isOk && body != null) showForm(body) else showFailure(R.string.server_unreachable)
            } catch (_: JSONException) {
                showFailure(R.string.server_unreachable)
            }
            whatHappened.serverToHyperswitch(DemoServer.call("GET", "/api/calls"))
        }
    }

    private fun setSaving(saving: Boolean) {
        saveButton.setText(if (saving) R.string.saving else action)
        saveButton.icon = if (saving) spinner() else null
        if (saving) resultCard.isVisible = false
    }

    private fun spinner(): IndeterminateDrawable<CircularProgressIndicatorSpec> {
        val style = com.google.android.material.R.style.Widget_Material3_CircularProgressIndicator_ExtraSmall
        return IndeterminateDrawable.createCircularDrawable(this, CircularProgressIndicatorSpec(this, null, 0, style))
    }

    private fun showSuccess(result: TokenizedCard) {
        val card = result.card
        showMessage(
            title = getString(if (result.savedCard == null) R.string.saved_title else R.string.cvc_title),
            // VGS reports no card, and a CVC alone has no last4.
            text = card?.last4?.let { getString(R.string.saved_card, card.brand, it) }.orEmpty(),
            code = getString(R.string.token_present),
            icon = R.drawable.ic_check,
            color = R.color.success,
            background = R.color.success_background,
            canRestart = true,
        )
    }

    protected fun showFailure(
        @StringRes text: Int,
        code: String = "",
        @StringRes title: Int = R.string.error_title,
        canRestart: Boolean = true,
    ) = showMessage(
        getString(title), getString(text), code, R.drawable.ic_error, R.color.error, R.color.error_background, canRestart,
    )

    private fun showMessage(
        title: String,
        text: String,
        code: String,
        @DrawableRes icon: Int,
        @ColorRes color: Int,
        @ColorRes background: Int,
        canRestart: Boolean,
    ) {
        val titleView: TextView = findViewById(R.id.resultTitle)
        titleView.text = title
        titleView.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        TextViewCompat.setCompoundDrawableTintList(titleView, getColorStateList(color))
        show(findViewById(R.id.resultText), text)
        show(findViewById(R.id.resultCode), code)
        findViewById<MaterialButton>(R.id.restartButton).isVisible = canRestart
        formCard.isVisible = !canRestart // there is no form left to fill in
        resultCard.setCardBackgroundColor(getColor(background))
        resultCard.strokeColor = getColor(color)
        resultCard.isVisible = true
    }

    private fun show(view: TextView, text: String) {
        view.text = text
        view.isVisible = text.isNotEmpty()
    }
}
