package io.hyperswitch.paymentmethods.react

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.ReactHost
import com.facebook.react.modules.core.DefaultHardwareBackBtnHandler
import io.hyperswitch.react.ReactNativeBootstrap
import io.hyperswitch.react.SdkHost
import io.hyperswitch.react.createSdkReactHost

/**
 * The Payment Methods SDK's React host, with its own bundle and native module. Every form and
 * every field is one React root on it.
 */
internal class PaymentMethodsRuntime private constructor(application: Application) :
    DefaultLifecycleObserver {

    val reactHost: ReactHost = createReactHost(application)

    /** Boots the host, and with it the bundle, ahead of the first form. Idempotent. */
    fun warmUp() {
        try {
            reactHost.start()
        } catch (_: Exception) {
        }
    }

    /**
     * React Native runs JS timers, and so every `fetch`, only while the host is resumed, so the
     * host follows [activity].
     */
    fun follow(activity: Activity) {
        onMain {
            if (activity is LifecycleOwner) {
                activity.lifecycle.addObserver(this)
            } else {
                resume(activity)
                activity.application.registerActivityLifecycleCallbacks(PlainActivityWatcher(activity))
            }
        }
    }

    override fun onResume(owner: LifecycleOwner) = resume(owner as Activity)

    override fun onPause(owner: LifecycleOwner) = reactHost.onHostPause()

    override fun onDestroy(owner: LifecycleOwner) {
        reactHost.onHostDestroy(owner as Activity)
        owner.lifecycle.removeObserver(this)
    }

    private fun resume(activity: Activity) =
        reactHost.onHostResume(activity, activity as? DefaultHardwareBackBtnHandler)

    private inner class PlainActivityWatcher(private val activity: Activity) :
        Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (activity === this.activity) resume(activity)
        }

        override fun onActivityPaused(activity: Activity) {
            if (activity === this.activity) reactHost.onHostPause()
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity !== this.activity) return
            reactHost.onHostDestroy(activity)
            activity.application.unregisterActivityLifecycleCallbacks(this)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    private fun createReactHost(application: Application): ReactHost {
        ReactNativeBootstrap.initialize(application)
        return createSdkReactHost(application, SdkHost.PAYMENT_METHODS, PaymentMethodsPackage())
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }

    companion object {
        @Volatile
        private var instance: PaymentMethodsRuntime? = null

        /** Created on first use and kept for the life of the process. */
        fun get(application: Application): PaymentMethodsRuntime =
            instance ?: synchronized(this) {
                instance ?: PaymentMethodsRuntime(application).also { instance = it }
            }
    }
}
