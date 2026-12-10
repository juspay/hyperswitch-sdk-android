package io.hyperswitch.react

import android.app.Application
import androidx.annotation.RestrictTo
import io.hyperswitch.logs.EventName
import io.hyperswitch.logs.HSLog
import io.hyperswitch.logs.HyperLogManager
import io.hyperswitch.logs.LogCategory
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide React Native setup, shared by every host the SDK runs (the payment sheet's, the
 * Payment Methods SDK's, payment-method management's). Runs once, whichever SDK starts first.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
object ReactNativeBootstrap {

    private val isInitialized = AtomicBoolean(false)

    val initialized: Boolean
        get() = isInitialized.get()

    fun initialize(application: Application) {
        try {
            synchronized(this) {
                if (isInitialized.get()) return
                HostEnvironment.installCrashHandler(application)
                HostEnvironment.bootstrapReactNative(application)
                isInitialized.set(true)
            }
        } catch (e: Exception) {
            logFailure(e)
        } catch (e: LinkageError) {
            /* React Native's native code did not load: SoLoader's UnsatisfiedLinkError, a missing
               class. Other errors (OutOfMemoryError) are left to the app. */
            logFailure(e)
        }
    }

    private fun logFailure(e: Throwable) {
        try {
            HyperLogManager.addLog(
                HSLog.LogBuilder()
                    .value("Failed to initialize Hyperswitch SDK: ${e.javaClass.name}: ${e.message}")
                    .category(LogCategory.API)
                    .eventName(EventName.CRASH_EVENT)
                    .logType("error")
                    .build()
            )
        } catch (_: Exception) {
        }
    }
}
