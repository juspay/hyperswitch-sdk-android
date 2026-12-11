package io.hyperswitch.paymentsession

import android.app.Activity
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.react.PaymentExitPayload
import io.hyperswitch.react.ResultHandler

/**
 * One `isGooglePaySupported` call. It runs on a wallet-widget surface of its own, which JS answers
 * through `updateWalletSupport` once the payment's data has loaded. Several can run at once and
 * nothing else holds them, so the running surface holds its check until it is answered
 * ([HeadlessSurface.hold]). Main thread.
 */
internal class WalletSupportCheck(private var callback: ((Boolean) -> Unit)?) {

    private var surface: HeadlessSurface? = null

    fun start(surface: HeadlessSurface) {
        this.surface = surface
        surface.hold(this)
    }

    /** JS's answer; `false` when the surface ended without one. */
    fun onSupport(supported: Boolean) {
        val callback = callback ?: return
        this.callback = null
        surface?.stop()
        surface = null
        callback(supported)
    }
}

/**
 * One `launchGooglePay` call. It runs on a wallet-widget surface of its own, whose first props ask
 * for the payment, and JS answers once through `exitHeadless`. The session holds the launch in
 * flight. Main thread.
 */
internal class WalletLaunch(
    /** Activity a redirect during the payment returns to. */
    redirectHost: Activity,
    private var resultHandler: ResultHandler?,
) {

    private val redirectReturn = RedirectReturn(redirectHost)
    private var surface: HeadlessSurface? = null

    fun start(surface: HeadlessSurface) {
        this.surface = surface
        redirectReturn.await()
    }

    fun onExit(payload: PaymentExitPayload) {
        val handler = resultHandler ?: return
        resultHandler = null
        redirectReturn.release()
        surface?.stop()
        surface = null
        handler(payload)
    }

    /** The session was closed. */
    fun stop(code: String, message: String) =
        onExit(PaymentExitPayload(PaymentResult.Failed(Throwable(message).apply { initCause(Throwable(code)) })))
}
