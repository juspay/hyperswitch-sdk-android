package io.hyperswitch.cardformdemo

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import io.hyperswitch.paymentmethods.CardDetails
import io.hyperswitch.paymentmethods.CardFormState
import io.hyperswitch.paymentmethods.TokenizeError
import io.hyperswitch.paymentmethods.TokenizedCard
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MASKED = "••••"

/** The only values shown from a server reply. Every other text and number is masked, the field names always stay. */
private val SHOWN = setOf(
    "vault_type", "environment", "error", "payment_method_type", "payment_method_subtype", "requires_cvv",
    "card_network", "last4_digits", "expiry_month", "expiry_year",
)

private fun masked(value: Any, name: String = ""): Any = when (value) {
    is JSONObject -> JSONObject().also { for (key in value.keys()) it.put(key, masked(value.get(key), key)) }
    is JSONArray -> JSONArray().also { for (i in 0 until value.length()) it.put(masked(value.get(i), name)) }
    JSONObject.NULL -> value
    else -> if (name in SHOWN) value else MASKED
}

/** An SDK message can quote what the app passed in, so anything that looks like a credential is masked. */
private fun maskedMessage(message: String) = message.replace(Regex("[A-Za-z0-9+/_=-]{24,}"), MASKED)

// Android writes "/" as "\/", which is hard to read in a URL.
private fun JSONObject.pretty() = toString(2).replace("\\/", "/")

/**
 * The "What happened" list: what your server, Hyperswitch and the SDK sent, in order. Only for this demo,
 * an app that takes real cards has no such list. No secret reaches it: see [masked].
 */
class WhatHappened(private val list: LinearLayout, private val integration: CardFormIntegration) {

    private enum class Step(@StringRes val title: Int) {
        APP_TO_SERVER(R.string.step_app_to_server),
        SERVER_TO_HYPERSWITCH(R.string.step_server_to_hyperswitch),
        SDK_SETUP(R.string.step_sdk_setup),
        SDK_EVENTS(R.string.step_sdk_events),
        RESULT(R.string.step_result),
        NEXT(R.string.step_next),
    }

    private class Event(val text: String, var count: Int)

    private val rows = Step.entries.associateWith { addRow(it) }
    private val events = ArrayDeque<Event>()
    private var vaultType = ""
    private var formState: CardFormState? = null

    fun reset() {
        events.clear()
        formState = null
        for (step in Step.entries) show(step, list.context.getString(R.string.step_waiting), "", R.color.waiting)
    }

    fun appToServer(call: ServerCall) {
        vaultType = call.body?.optJSONObject("vault_details")?.optString("vault_type").orEmpty()
        val details = buildString {
            appendLine("${call.method} ${call.url}")
            appendLine("status: ${call.status ?: "no answer"}")
            appendLine("time: ${call.durationMs} ms")
            append("\nresponse:\n${call.body?.let { (masked(it) as JSONObject).pretty() } ?: "none"}")
        }
        val color = if (call.isOk) R.color.primary else R.color.error
        show(Step.APP_TO_SERVER, "${call.status ?: "No answer"} · ${call.durationMs} ms", details, color)
    }

    /** The server masks these calls itself, see `GET /api/calls` in `server/server.js`. */
    fun serverToHyperswitch(call: ServerCall) {
        try {
            showServerCalls(call.body?.getJSONArray("calls") ?: throw JSONException("no reply"))
        } catch (_: JSONException) {
            show(Step.SERVER_TO_HYPERSWITCH, "Your server did not answer", "", R.color.error)
        }
    }

    private fun showServerCalls(calls: JSONArray) {
        val entries = List(calls.length()) { calls.getJSONObject(it) }
        val details = entries.withIndex().joinToString("\n\n\n") { (i, entry) ->
            buildString {
                appendLine("${i + 1}. ${entry.getString("step")}")
                appendLine("${entry.getString("method")} ${entry.getString("url")}")
                appendLine("status: ${entry.get("status")}, ${entry.get("duration_ms")} ms")
                if (!entry.isNull("note")) appendLine("note: ${entry.getString("note")}")
                appendLine("\nheaders:\n${entry.getJSONObject("headers").pretty()}")
                if (!entry.isNull("request")) appendLine("\nrequest:\n${entry.getJSONObject("request").pretty()}")
                append("\nresponse:\n${entry.optJSONObject("response")?.pretty() ?: "none"}")
            }
        }
        // A note explains an answer that looks like an error but is expected.
        val failed = entries.any { it.isNull("note") && it.optInt("status") !in 200..299 }
        show(Step.SERVER_TO_HYPERSWITCH, "${entries.size} calls", details, if (failed) R.color.error else R.color.primary)
    }

    private fun showSetup() {
        val environment = integration.config.environment
        val status = integration.cardForm.status
        val details = """
            HyperswitchConfiguration
              publishableKey: $MASKED
              profileId: $MASKED
              environment: $environment

            PaymentMethodSessionConfiguration
              vaultDetails: $vaultType, sdkAuthorization $MASKED
              appearance: set, see CardFormIntegration.kt
              locale: not set

            CardForm
              status: $status
        """.trimIndent()
        show(Step.SDK_SETUP, "$environment · $vaultType vault · $status", details)
    }

    fun formChanged(state: CardFormState) {
        formState = state
        showEvents()
    }

    fun event(text: String) {
        val last = events.lastOrNull()
        if (last?.text == text) last.count++ else events.add(Event(text, 1))
        if (events.size > 20) events.removeFirst()
        showEvents()
    }

    private fun showEvents() {
        showSetup() // an event can change the form's status
        val state = formState
        val details = buildString {
            if (state != null) {
                appendLine("Latest form state, from CardForm.onChange")
                appendLine("  isComplete: ${state.isComplete}")
                appendLine("  isValid: ${state.isValid}")
                state.card?.let { appendLine(describe(it)) }
                for ((type, field) in state.fields) {
                    appendLine("  $type: ${if (field.isValid) "valid" else field.error ?: "not complete"}")
                }
                appendLine()
            }
            append("Last events\n")
            append(events.joinToString("\n") { "  ${it.text}${if (it.count > 1) " ×${it.count}" else ""}" })
        }
        show(Step.SDK_EVENTS, if (state?.isValid == true) "Form is valid" else "Form is not valid yet", details)
    }

    fun tokenized(result: TokenizedCard) {
        showSetup()
        val details = buildString {
            appendLine("TokenizeResult.Success")
            appendLine("  vaultType: ${result.vaultType}")
            appendLine("  tokens:")
            for (name in result.tokens.keys) appendLine("    $name: $MASKED")
            appendLine("  savedCard: ${if (result.savedCard == null) "null" else "present"}")
            appendLine("  raw, keys only: ${(result.raw as? Map<*, *>)?.keys ?: result.raw?.javaClass?.simpleName}")
            append("  card:${result.card?.let { "\n" + describe(it).prependIndent("  ") } ?: " null"}")
        }
        show(Step.RESULT, "Success", details)
        next(isCvc = result.savedCard != null)
    }

    fun tokenizeFailed(error: TokenizeError) {
        showSetup()
        val details = """
            TokenizeResult.Failure
              kind: ${error.kind}
              code: ${error.code}
              message: ${maskedMessage(error.message)}
        """.trimIndent()
        show(Step.RESULT, "Failure · ${error.code}", details, R.color.error)
    }

    /** The request bodies from "Use the token to pay". */
    private fun next(isCvc: Boolean) {
        val body = if (isCvc) {
            """
            {
              "payment_method": "card",
              "payment_token": "token_...",
              "payment_method_data": {
                "card_token": {
                  "card_cvc_token": "token_..."
                }
              }
            }
            """
        } else {
            """
            {
              "payment_method": "card",
              "payment_method_type": "credit",
              "payment_token": "token_..."
            }
            """
        }
        val details = "Confirm the payment with your secret API key:\n\nPOST {BASE}/payments/{payment_id}/confirm\n\n"
        show(Step.NEXT, "Example, not run by this demo", details + body.trimIndent())
    }

    private fun describe(card: CardDetails) = """
        |  brand: ${card.brand}
        |  bin: ${card.bin}
        |  extendedBin: ${card.extendedBin}
        |  last4: ${card.last4}
        |  expiry: ${card.expiryMonth}/${card.expiryYear}
    """.trimMargin()

    private fun show(step: Step, summary: String, details: String, @ColorRes color: Int = R.color.primary) {
        val row = rows.getValue(step)
        row.findViewById<TextView>(R.id.summary).text = summary
        row.findViewById<TextView>(R.id.details).text = details
        if (details.isEmpty()) open(row, false)
        row.findViewById<View>(R.id.number).backgroundTintList =
            ColorStateList.valueOf(list.context.getColor(color))
    }

    private fun addRow(step: Step): View {
        val row = LayoutInflater.from(list.context).inflate(R.layout.item_step, list, false)
        val details: TextView = row.findViewById(R.id.details)
        row.findViewById<TextView>(R.id.number).text = "${step.ordinal + 1}"
        row.findViewById<TextView>(R.id.title).setText(step.title)
        row.setOnClickListener { open(row, !details.isVisible && details.text.isNotEmpty()) }
        list.addView(row)
        return row
    }

    private fun open(row: View, open: Boolean) {
        row.findViewById<View>(R.id.details).isVisible = open
        row.findViewById<View>(R.id.arrow).rotation = if (open) 180f else 0f
    }
}
