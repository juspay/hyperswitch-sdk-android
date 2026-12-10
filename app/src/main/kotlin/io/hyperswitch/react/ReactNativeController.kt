package io.hyperswitch.react

import android.app.Application
import android.content.Context
import com.facebook.react.ReactHost
import io.hyperswitch.BuildConfig
import io.hyperswitch.R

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

    fun getIsInitialized(): Boolean = ReactNativeBootstrap.initialized

    /** One-time, process-wide. Safe to call repeatedly. */
    fun initialize(application: Application) {
        synchronized(this) {
            if (this.application == null) this.application = application
        }
        // React Native itself is set up once per process, by whichever SDK starts first.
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
        return createSdkReactHost(
            application,
            SdkHost.PAYMENTS,
            HyperPackage(runtime),
            bundlePath = getBundleFromAirborne(application),
        )
    }

    /** OTA bundle path if configured, else the bundled asset. */
    private fun getBundleFromAirborne(application: Application): String {
        try {
            val airborneUrl = application.getString(R.string.hyperOTAEndPoint)
            if (airborneUrl != "hyperOTA_END_POINT_") {
                val airborneClass = Class.forName("io.hyperswitch.airborne.AirborneOTA")
                val constructor = airborneClass.getConstructor(
                    Context::class.java,
                    String::class.java,
                    String::class.java
                )
                val instance = constructor.newInstance(
                    application.applicationContext,
                    BuildConfig.VERSION_NAME,
                    airborneUrl
                )
                val getBundlePath = airborneClass.getMethod("getBundlePath")
                return getBundlePath.invoke(instance) as String
            }
        } catch (_: Exception) {}
        return "assets://${SdkHost.PAYMENTS.bundleAssetName}"
    }

}
