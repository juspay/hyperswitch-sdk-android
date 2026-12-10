package io.hyperswitch.react

import android.app.Application
import androidx.annotation.RestrictTo
import com.facebook.react.ReactHost
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.JSBundleLoader
import com.facebook.react.common.annotations.UnstableReactNativeAPI
import com.facebook.react.defaults.DefaultComponentsRegistry
import com.facebook.react.defaults.DefaultReactHostDelegate
import com.facebook.react.defaults.DefaultTurboModuleManagerDelegate
import com.facebook.react.fabric.ComponentFactory
import com.facebook.react.runtime.ReactHostImpl
import com.facebook.react.runtime.hermes.HermesInstance
import io.hyperswitch.logs.EventName
import io.hyperswitch.logs.HSLog
import io.hyperswitch.logs.HyperLogManager
import io.hyperswitch.logs.LogCategory

/** The React hosts the SDK runs. Each is its own realm, over its own entry file and bundle. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
enum class SdkHost(val jsMainModulePath: String, val bundleAssetName: String) {
    PAYMENTS("index", "hyperswitch.bundle"),
    PAYMENT_METHODS("index.payment-methods", "hyperswitch-payment-methods.bundle"),
    PAYMENT_METHOD_MANAGEMENT("index.payment-method-management", "hyperswitch-payment-method-management.bundle"),
}

/**
 * Builds [host]'s React host the way DefaultReactHost.getDefaultReactHost does. What depends on
 * the process the SDK runs in (packages, bundle source, dev support) comes from
 * [HostEnvironment]; [sdkPackage] is the SDK's own package for this host. [bundlePath], an
 * `assets://` URL or a file path, is the host's bundle in the app's assets unless the SDK that
 * owns the host loads it from elsewhere (the payment sheet's over-the-air bundle).
 *
 * [onJsError], when given, takes a JavaScript error that React Native would otherwise throw on to
 * the app's uncaught-exception handler, ending the app (release builds; a debug build shows its red
 * box instead). The error is logged without its text, which can quote what a field held. React
 * Native stops the host's instance after it either way. Without [onJsError], React Native's default
 * applies and the error is thrown on, as the payment sheet has always had it.
 */
@OptIn(UnstableReactNativeAPI::class)
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun createSdkReactHost(
    application: Application,
    host: SdkHost,
    sdkPackage: ReactPackage,
    bundlePath: String = HostEnvironment.bundlePath(application, host),
    onJsError: ((Exception) -> Unit)? = null,
): ReactHost {
    val bundleLoader = if (bundlePath.startsWith("assets://")) {
        JSBundleLoader.createAssetLoader(application, bundlePath, true)
    } else {
        JSBundleLoader.createFileLoader(bundlePath)
    }

    val delegate = DefaultReactHostDelegate(
        jsMainModulePath = host.jsMainModulePath,
        jsBundleLoader = bundleLoader,
        reactPackages = HostEnvironment.reactPackages(application, host).apply { add(sdkPackage) },
        jsRuntimeFactory = HermesInstance(),
        exceptionHandler = exceptionHandlerFor(host, onJsError),
        turboModuleManagerDelegateBuilder = DefaultTurboModuleManagerDelegate.Builder(),
    )

    val componentFactory = ComponentFactory()
    DefaultComponentsRegistry.register(componentFactory)

    return ReactHostImpl(
        application,
        delegate,
        componentFactory,
        HostEnvironment.allowPackagerServerAccess,
        HostEnvironment.useDevSupport,
    )
}

private fun exceptionHandlerFor(host: SdkHost, onJsError: ((Exception) -> Unit)?): (Exception) -> Unit {
    if (onJsError == null) return { error -> throw error }
    return { error ->
        try {
            HyperLogManager.addLog(
                HSLog.LogBuilder()
                    .value("A JavaScript error stopped the ${host.name} React host: ${error.javaClass.name}")
                    .category(LogCategory.USER_EVENT)
                    .eventName(EventName.CRASH_EVENT)
                    .logType("error")
                    .build()
            )
        } catch (_: Exception) {
        }
        /* Thrown from here, it would reach the app's uncaught-exception handler after all. */
        try {
            onJsError(error)
        } catch (_: Exception) {
        }
    }
}
