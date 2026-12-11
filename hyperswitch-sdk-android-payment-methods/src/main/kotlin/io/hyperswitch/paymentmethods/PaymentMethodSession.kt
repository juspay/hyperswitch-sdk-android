package io.hyperswitch.paymentmethods

import android.app.Activity
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.paymentmethods.react.PaymentMethodsRuntime
import io.hyperswitch.sdk.HyperswitchInstance

/**
 * What a payment method session needs. [vaultDetails] comes from the `vault_details` your
 * server's payment method session returned.
 */
data class PaymentMethodSessionConfiguration(
    val vaultDetails: VaultDetails,
    /** The lowest appearance layer of every form of this session. */
    val appearance: CardForm.Appearance? = null,
    /** The language of field labels and error messages, such as `en` or `fr`. */
    val locale: String? = null,
)

/** A payment method session: the place card forms come from. */
class PaymentMethodSession internal constructor(
    private val activity: Activity,
    private val hyperswitchConfiguration: HyperswitchBaseConfiguration,
    private val configuration: PaymentMethodSessionConfiguration,
) {

    init {
        /* Starts the Payment Methods engine loading, so the first form does not wait for it. */
        PaymentMethodsRuntime.get(activity.application).apply {
            follow(activity)
            warmUp()
        }
    }

    fun createCardForm(configuration: CardForm.Configuration = CardForm.Configuration()): CardForm =
        CardForm(activity, hyperswitchConfiguration, this.configuration, configuration)
}

/** An instance made without a configuration has no key; the form then says so itself. */
fun HyperswitchInstance.initPaymentMethodSession(configuration: PaymentMethodSessionConfiguration): PaymentMethodSession =
    PaymentMethodSession(activity, hsConfig ?: HyperswitchConfiguration(), configuration)
