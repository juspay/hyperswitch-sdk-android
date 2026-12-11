package io.hyperswitch.paymentsession

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.wallet.IsReadyToPayRequest
import com.google.android.gms.wallet.Wallet
import com.google.android.gms.wallet.WalletConstants

/** Whether this device can pay with Google Pay at all, whatever the payment. */
internal object GooglePayReadiness {

    /** A Google Play services call that never completes counts as not ready, as Stripe's does. */
    private const val TIMEOUT_MS = 30_000L

    /** Cards on the auth methods and networks this device check, and a merchant's `PayButton`, use. */
    const val ALLOWED_PAYMENT_METHODS =
        """[{"type":"CARD","parameters":{"allowedAuthMethods":["PAN_ONLY","CRYPTOGRAM_3DS"],"allowedCardNetworks":["AMEX","DISCOVER","JCB","MASTERCARD","VISA"]}}]"""

    private const val IS_READY_TO_PAY_REQUEST =
        """{"apiVersion":2,"apiVersionMinor":0,"allowedPaymentMethods":$ALLOWED_PAYMENT_METHODS}"""

    /**
     * Main thread. [callback] runs once, on the main thread: Google Play services are available
     * and Google Pay is ready to pay with a card. A sandbox publishable key checks Google Pay's
     * test environment, as the SDK's Google Pay payments do.
     */
    fun check(context: Context, publishableKey: String?, callback: (Boolean) -> Unit) {
        var answered = false
        val answer = { ready: Boolean ->
            if (!answered) {
                answered = true
                callback(ready)
            }
        }
        try {
            if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) != ConnectionResult.SUCCESS) {
                return answer(false)
            }
            val environment =
                if (publishableKey?.startsWith("pk_snd_") == true) WalletConstants.ENVIRONMENT_TEST
                else WalletConstants.ENVIRONMENT_PRODUCTION
            Wallet.getPaymentsClient(context, Wallet.WalletOptions.Builder().setEnvironment(environment).build())
                .isReadyToPay(IsReadyToPayRequest.fromJson(IS_READY_TO_PAY_REQUEST))
                .addOnCompleteListener { task ->
                    answer(runCatching { task.getResult(ApiException::class.java) == true }.getOrDefault(false))
                }
            Handler(Looper.getMainLooper()).postDelayed({ answer(false) }, TIMEOUT_MS)
        } catch (_: Exception) {
            answer(false)
        }
    }
}
