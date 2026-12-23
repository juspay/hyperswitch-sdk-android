package io.hyperswitch.react

import android.app.Application
import android.content.Context
import com.facebook.react.ReactPackage
import com.facebook.react.defaults.DefaultNewArchitectureEntryPoint
import com.facebook.react.soloader.OpenSourceMergedSoMapping
import com.facebook.react.uimanager.DisplayMetricsHolder
import com.facebook.soloader.SoLoader
import io.hyperswitch.reactnative.BuildConfig
import io.hyperswitch.reactnative.R
import io.hyperswitch.logs.CrashHandler

/**
 * What the process hosting the SDK decides, chosen at compile time. This copy is the native
 * SDK's: the SDK is the only React Native in the process, so it bootstraps it, installs its crash
 * handler and runs every package the SDK build autolinked.
 *
 * Code that compiles `src/main` into another host (an app that already runs React Native)
 * provides its own `io.hyperswitch.react.HostEnvironment` with the same members instead of this
 * file.
 */
internal object HostEnvironment {

    private var crashHandler: CrashHandler? = null

    /** Installs the SDK's uncaught-exception handler once, even when a failed start is retried. */
    fun installCrashHandler(application: Application) {
        if (crashHandler == null) {
            crashHandler = CrashHandler.install(application, BuildConfig.VERSION_NAME)
        }
    }

    /**
     * Process-wide React Native setup; runs once. `DefaultNewArchitectureEntryPoint.load()` may
     * run only once per process, so a host whose app already called it must not call it again.
     */
    fun bootstrapReactNative(application: Application) {
        SoLoader.init(application, OpenSourceMergedSoMapping)
        DisplayMetricsHolder.initDisplayMetricsIfNotInitialized(application.applicationContext)
        DefaultNewArchitectureEntryPoint.load()
    }

    /** Third-party packages [host] runs; the caller adds the SDK's own package to the list. */
    fun reactPackages(application: Application, host: SdkHost): MutableList<ReactPackage> =
        PackageList(application).packages

    /** Where [host]'s bundle loads from: an `assets://` URL, or a file path. */
    fun bundlePath(application: Application, host: SdkHost): String = when (host) {
        SdkHost.PAYMENTS -> getBundleFromAirborne(application)
        else -> "assets://${host.bundleAssetName}"
    }

    val allowPackagerServerAccess: Boolean = true

    val useDevSupport: Boolean = BuildConfig.DEBUG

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
