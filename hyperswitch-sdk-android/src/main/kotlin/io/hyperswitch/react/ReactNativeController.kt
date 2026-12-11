package io.hyperswitch.react

import android.app.Application
import com.facebook.react.ReactHost

/** Process-wide React Native setup and the one shared runtime. */
object ReactNativeController {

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

    fun getIsInitialized(): Boolean = ReactNativeBootstrap.isInitialized()

    /** One-time, process-wide. Safe to call repeatedly. */
    fun initialize(application: Application) {
        if (this.application == null) this.application = application
        ReactNativeBootstrap.initialize(application)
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
