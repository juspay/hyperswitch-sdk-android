package io.hyperswitch.react

import android.app.Application
import androidx.annotation.RestrictTo
import io.hyperswitch.logs.EventName
import io.hyperswitch.logs.HSLog
import io.hyperswitch.logs.HyperLogManager
import io.hyperswitch.logs.LogCategory
import java.util.concurrent.atomic.AtomicBoolean

@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
object ReactNativeBootstrap {

    private val isInitialized = AtomicBoolean(false)

    fun isInitialized(): Boolean = isInitialized.get()

    /** One-time, process-wide. Safe to call repeatedly. */
    fun initialize(application: Application) {
        try {
            synchronized(this) {
                if (isInitialized.get()) return

                HostEnvironment.installCrashHandler(application)
                HostEnvironment.bootstrapReactNative(application)

                isInitialized.set(true)
            }
        } catch (e: Exception) {
            HyperLogManager.addLog(
                HSLog.LogBuilder()
                    .value("Failed to initialize Hyperswitch SDK: ${e.message}")
                    .category(LogCategory.API)
                    .eventName(EventName.CRASH_EVENT)
                    .logType("error")
                    .build()
            )
        }
    }
}
