package io.hyperswitch.demoapp.core

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import io.hyperswitch.demoapp.R

class OrderSummary(container: LinearLayout) {

    val view: View = container.inflate(R.layout.view_order_summary).also(container::addView)

    private val amount: TextView = view.findViewById(R.id.amount)
    private val currency: Chip = view.findViewById(R.id.currency)
    private val paymentId: TextView
    private val profile: TextView

    init {
        val details = view.findViewById<LinearLayout>(R.id.details)
        val pending = view.context.getString(R.string.order_not_created)
        paymentId = details.keyValue(view.context.getString(R.string.order_payment_id), pending)
        profile = details.keyValue(view.context.getString(R.string.order_profile), pending)
        show(Money(0, "USD"))
    }

    fun show(money: Money) {
        amount.text = money.format()
        currency.text = money.currency
    }

    fun show(intent: PaymentIntent) {
        show(intent.amount)
        paymentId.text = intent.paymentId
        profile.text = intent.profileId
    }
}
