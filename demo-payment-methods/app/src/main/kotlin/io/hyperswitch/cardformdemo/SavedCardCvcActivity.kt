package io.hyperswitch.cardformdemo

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.RadioGroup
import com.google.android.material.radiobutton.MaterialRadioButton
import org.json.JSONObject

/** Pick a saved card and enter only its CVC: section 2.5 of the guide. */
class SavedCardCvcActivity :
    CardScreenActivity(R.string.saved_card_cvc, R.string.saved_card_cvc_description, R.string.confirm_cvc) {

    override val sessionRoute = "/api/saved-cards"

    override fun showForm(reply: JSONObject) {
        container.removeAllViews()
        val list = reply.getJSONArray("customer_payment_methods")
        val entries = List(list.length()) { list.getJSONObject(it) }
        if (entries.isEmpty()) {
            showFailure(R.string.no_saved_cards, title = R.string.no_saved_cards_title)
            return
        }
        container.addView(cardPicker(entries), MATCH_PARENT, WRAP_CONTENT)
        integration.showCvcForm(reply.getJSONObject("vault_details"), entries.first(), container)
    }

    private fun cardPicker(entries: List<JSONObject>): RadioGroup {
        val picker = RadioGroup(this)
        for (entry in entries) {
            val card = entry.getJSONObject("payment_method_data").getJSONObject("card")
            val button = MaterialRadioButton(this)
            button.text = getString(R.string.saved_card, card.getString("card_network"), card.getString("last4_digits"))
            button.setOnClickListener { integration.changeSavedCard(entry) }
            picker.addView(button, MATCH_PARENT, WRAP_CONTENT)
        }
        picker.check(picker.getChildAt(0).id)
        return picker
    }
}
