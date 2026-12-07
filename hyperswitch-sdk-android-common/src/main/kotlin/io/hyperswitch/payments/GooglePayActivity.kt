package io.hyperswitch.payments

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import com.google.android.gms.wallet.AutoResolveHelper
import com.google.android.gms.wallet.PaymentData
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/**
 * Shows Google's sheet for one launch of [GooglePayCallbackManager] and answers that launch, through
 * the receiver its Intent carries, exactly once however the activity ends.
 */
class GooglePayActivity : Activity() {

    private val gPayRequestCode = 1212
    private var receiver: ResultReceiver? = null
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receiver = resultReceiver()

        // Recreated while Google's sheet is up: its result still arrives in onActivityResult.
        if (savedInstanceState != null) return
        // Nobody to answer: there is no one to pay for.
        if (receiver == null) {
            finish()
            return
        }

        val gPayRequest = try {
            JSONObject(intent.getStringExtra(GooglePayCallbackManager.EXTRA_REQUEST) ?: "")
        } catch (_: JSONException) {
            handleError("Failure")
            return
        }
        if (!gPayRequest.has("paymentDataRequest") || !gPayRequest.has("environment")) {
            handleError("Failure")
            return
        }

        try {
            val paymentDataRequest = gPayRequest.getJSONObject("paymentDataRequest")
            val environment = gPayRequest.getString("environment").uppercase(Locale.ROOT)
            val model = GooglePayViewModel(applicationContext)
            model.fetchCanUseGooglePay(paymentDataRequest, environment)
            // Google's sheet answers through onActivityResult with gPayRequestCode.
            AutoResolveHelper.resolveTask(
                model.getLoadPaymentDataTask(paymentDataRequest),
                this,
                gPayRequestCode,
            )
        } catch (_: Exception) {
            handleError("Failure")
        }
    }

    private fun handlePaymentSuccess(paymentData: PaymentData) {
        answer(mutableMapOf<String, String?>().apply {
            try {
                put("paymentMethodData", JSONObject(paymentData.toJson()).toString())
            } catch (error: JSONException) {
                put("error", error.message)
            }
        })
    }

    private fun handleError(message: String) {
        answer(mapOf("error" to message))
    }

    private fun answer(data: Map<String, String?>) {
        send(data)
        if (!isFinishing) finish()
    }

    private fun send(data: Map<String, String?>) {
        if (answered) return
        answered = true
        receiver?.send(RESULT_OK, Bundle().apply { data.forEach { (key, value) -> putString(key, value) } })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != gPayRequestCode) return

        val paymentData = if (resultCode == RESULT_OK) data?.let(PaymentData::getFromIntent) else null
        when {
            paymentData != null -> handlePaymentSuccess(paymentData)
            resultCode == RESULT_CANCELED -> handleError("Cancel")
            else -> handleError("Failure")
        }
    }

    override fun onDestroy() {
        // Closed without a result, e.g. back pressed before Google's sheet appeared. A recreated
        // activity is not finishing, and its successor answers instead.
        if (isFinishing) send(mapOf("error" to "Cancel"))
        super.onDestroy()
    }

    private fun resultReceiver(): ResultReceiver? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(GooglePayCallbackManager.EXTRA_RESULT_RECEIVER, ResultReceiver::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(GooglePayCallbackManager.EXTRA_RESULT_RECEIVER)
        }
}
