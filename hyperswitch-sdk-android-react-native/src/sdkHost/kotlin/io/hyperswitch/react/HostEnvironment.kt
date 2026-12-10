package io.hyperswitch.react

import android.app.Application
import com.facebook.react.ReactPackage
import com.facebook.react.defaults.DefaultNewArchitectureEntryPoint
import com.facebook.react.soloader.OpenSourceMergedSoMapping
import com.facebook.react.uimanager.DisplayMetricsHolder
import com.facebook.soloader.SoLoader
import io.hyperswitch.reactnative.BuildConfig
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

    /** Installs the SDK's uncaught-exception handler; runs once, before [bootstrapReactNative]. */
    fun installCrashHandler(application: Application) {
        Thread.setDefaultUncaughtExceptionHandler(
            CrashHandler(application, BuildConfig.VERSION_NAME)
        )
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

    /** Where [host]'s bundle loads from by default: the app's assets. */
    fun bundlePath(application: Application, host: SdkHost): String = "assets://${host.bundleAssetName}"

    val allowPackagerServerAccess: Boolean = true

    val useDevSupport: Boolean = BuildConfig.DEBUG
}
