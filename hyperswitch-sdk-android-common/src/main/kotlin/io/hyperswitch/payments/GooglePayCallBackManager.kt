package io.hyperswitch.payments

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver

typealias Callback = (Map<String, Any?>) -> Unit

/**
 * Starts a [GooglePayActivity] for one Google Pay payment. The callback travels with the launch,
 * inside its Intent as a [ResultReceiver], so nothing is held here: every launch answers its own
 * caller, and an activity recreated while Google's sheet is up still finds the receiver in its
 * Intent.
 */
object GooglePayCallbackManager {
    internal const val EXTRA_REQUEST = "googlePayRequest"
    internal const val EXTRA_RESULT_RECEIVER = "googlePayResultReceiver"

    fun setCallback(appContext: Context, request: String, newCallback: Callback) {
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                newCallback(resultData?.let { data -> data.keySet().associateWith { data.getString(it) } } ?: emptyMap())
            }
        }
        val intent = Intent(appContext, GooglePayActivity::class.java)
            .putExtra(EXTRA_REQUEST, request)
            .putExtra(EXTRA_RESULT_RECEIVER, receiver)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(intent)
        } catch (_: RuntimeException) {
            newCallback(mapOf("error" to "Failure"))
        }
    }
}
