package io.hyperswitch.react

import android.app.Application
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

/** The React hosts the SDK runs. Each is its own realm, over its own entry file and bundle. */
internal enum class SdkHost(val jsMainModulePath: String, val bundleAssetName: String) {
    PAYMENTS("index", "hyperswitch.bundle"),
    PAYMENT_METHODS("index.payment-methods", "hyperswitch-payment-methods.bundle"),
    PAYMENT_METHOD_MANAGEMENT("index.payment-method-management", "hyperswitch-payment-method-management.bundle"),
}

/**
 * Builds [host]'s React host the way DefaultReactHost.getDefaultReactHost does. What depends on
 * the process the SDK runs in (packages, bundle source, dev support) comes from
 * [HostEnvironment]; [sdkPackage] is the SDK's own package for this host.
 */
@OptIn(UnstableReactNativeAPI::class)
internal fun createSdkReactHost(
    application: Application,
    host: SdkHost,
    sdkPackage: ReactPackage,
): ReactHost {
    val bundlePath = HostEnvironment.bundlePath(application, host)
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
