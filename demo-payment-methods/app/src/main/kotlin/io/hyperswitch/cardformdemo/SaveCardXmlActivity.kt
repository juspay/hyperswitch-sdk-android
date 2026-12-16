package io.hyperswitch.cardformdemo

import android.os.Bundle
import org.json.JSONObject

/** Save a card, with the fields declared in `res/layout/card_fields.xml`: section 2.6 of the guide. */
class SaveCardXmlActivity : CardScreenActivity(R.string.save_card_xml, R.string.save_card_xml_description) {

    override val sessionRoute = "/api/payment-method-session"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layoutInflater.inflate(R.layout.card_fields, container)
    }

    override fun showForm(reply: JSONObject) = integration.bindCardForm(
        reply.getJSONObject("vault_details"),
        findViewById(R.id.cardNumber),
        findViewById(R.id.cardExpiry),
        findViewById(R.id.cardCvc),
    )
}
