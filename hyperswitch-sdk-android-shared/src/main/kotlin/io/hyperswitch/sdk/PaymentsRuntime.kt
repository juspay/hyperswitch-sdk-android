package io.hyperswitch.sdk

import android.app.Activity
import android.util.Log
import androidx.annotation.RestrictTo
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration

/**
 * The payment sheet's side of [Hyperswitch] and [HyperswitchInstance]. The payment sheet
 * (hyperswitch-sdk-android) implements it as [PaymentsRuntime.ENTRY_CLASS]; an app without the
 * payment sheet has none, and the other SDKs work without it.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
interface PaymentsRuntimeEntry {
    /** Boots the payments React host ahead of the first session (Hyperswitch.init). */
    fun warmUp(activity: Activity, configuration: HyperswitchBaseConfiguration?)

    /** HyperswitchInstance.initPaymentSession: returns once the session's prefetch surface runs. */
    suspend fun initPaymentSession(instance: HyperswitchInstance, configuration: PaymentSessionConfiguration): PaymentSession

    /** HyperswitchInstance.elements: returns once the elements' session is ready. */
    suspend fun elements(instance: HyperswitchInstance, configuration: PaymentSessionConfiguration): Elements
}

/**
 * Finds the payment sheet by its class name, as Class.forName finds the over-the-air plugin, so that
 * this library does not depend on it. [PaymentSession] and [Elements] are the payment sheet's
 * classes; this library is compiled against their names only (hyperswitch-sdk-android-shared-stubs).
 */
internal object PaymentsRuntime {
    /** Kept by hyperswitch-sdk-android's consumer rules. */
    const val ENTRY_CLASS = "io.hyperswitch.sdk.HyperswitchPaymentsRuntime"

    /**
     * The payment sheet's entry point, or null when the app does not include it. A payment sheet
     * that is present but cannot start (its class fails to load, or it is of another version)
     * throws an IllegalStateException here instead of being reported as missing.
     */
    val entry: PaymentsRuntimeEntry? by lazy {
        val type = try {
            Class.forName(ENTRY_CLASS)
        } catch (_: ClassNotFoundException) {
            return@lazy null
        } catch (e: LinkageError) {
            throw unusable(e)
        }
        try {
            type.getField("INSTANCE").get(null) as PaymentsRuntimeEntry
        } catch (e: ReflectiveOperationException) {
            throw unusable(e)
        } catch (e: ClassCastException) {
            throw unusable(e)
        } catch (e: LinkageError) {
            throw unusable(e)
        }
    }

    /**
     * For Hyperswitch.init's warm-up, which must not fail init: a payment sheet that cannot start
     * is logged and skipped here. A session asked for later still fails, through [require].
     */
    fun entryForWarmUp(): PaymentsRuntimeEntry? = try {
        entry
    } catch (e: IllegalStateException) {
        Log.w(TAG, e.message, e.cause)
        null
    }

    private fun unusable(cause: Throwable) = IllegalStateException(
        "The payment sheet (io.hyperswitch:hyperswitch-sdk-android) is in the app but could not be " +
            "loaded: its version may not match this SDK's.",
        cause,
    )

    private const val TAG = "Hyperswitch"

    fun require(): PaymentsRuntimeEntry = entry ?: throw IllegalStateException(
        "Payment sessions and elements are in io.hyperswitch:hyperswitch-sdk-android; add it to the app's dependencies."
    )
}
