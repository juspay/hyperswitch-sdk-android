package io.hyperswitch.cardformdemo

import org.json.JSONObject

/** Save a card, with the fields created in code: sections 2.2 to 2.4 of the guide. */
class SaveCardActivity : CardScreenActivity(R.string.save_card, R.string.save_card_description) {

    override val sessionRoute = "/api/payment-method-session"

    override fun showForm(reply: JSONObject) =
        integration.showCardForm(reply.getJSONObject("vault_details"), container)
}
