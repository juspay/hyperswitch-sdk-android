package io.hyperswitch.react

import android.app.Application
import com.facebook.react.ReactHost
import io.hyperswitch.logs.EventName
import io.hyperswitch.logs.HSLog
import io.hyperswitch.logs.HyperLogManager
import io.hyperswitch.logs.LogCategory
import java.util.concurrent.atomic.AtomicBoolean

/** Process-wide React Native setup and the one shared runtime. */
object ReactNativeController {

    private val isInitialized = AtomicBoolean(false)

    @Volatile
    private var application: Application? = null

    /**
     * The shared runtime. One host renders every surface of every PaymentSession
     * and widget; it is created on first use and lives for the process.
     */
    val runtime: HyperReactRuntime by lazy {
        HyperReactRuntime(checkNotNull(application) {
            "ReactNativeController.initialize() must run before the React runtime is used"
        })
    }

    fun getIsInitialized(): Boolean = isInitialized.get()

    /** One-time, process-wide. Safe to call repeatedly. */
    fun initialize(application: Application) {
        try {
            synchronized(this) {
                if (isInitialized.get()) return
                this.application = application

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

    /**
     * Boots the shared host so the bundle is evaluated before the first session
     * needs it. Idempotent; a running host ignores it.
     */
    fun warmUp() {
        try {
            runtime.reactHost.start()
        } catch (_: Exception) {}
    }

    /** Called once, from [runtime]. */
    internal fun createReactHost(application: Application, runtime: HyperReactRuntime): ReactHost {
        initialize(application)
        return createSdkReactHost(application, SdkHost.PAYMENTS, HyperPackage(runtime))
    }

}
