package io.hyperswitch.paymentmethods.react

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.ReactHost
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DefaultHardwareBackBtnHandler
import io.hyperswitch.react.ReactNativeBootstrap
import io.hyperswitch.react.SdkHost
import io.hyperswitch.paymentmethods.CardForm
import io.hyperswitch.react.createSdkReactHost
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The Payment Methods SDK's React host. A separate realm from the payments host: its own
 * bundle, its own native module, and none of the payments modules. Every form and every
 * field is one React root on it, told apart by root tag.
 */
internal class PaymentMethodsRuntime private constructor(application: Application) :
    DefaultLifecycleObserver {

    private val moduleRef = AtomicReference<WeakReference<PaymentMethodsModule>?>(null)

    /** The forms open on this host, so that an error that stops it can end them. Weakly held. */
    private val openForms: MutableSet<CardForm> = Collections.newSetFromMap(WeakHashMap())

    val reactHost: ReactHost = createReactHost(application)

    fun attach(module: PaymentMethodsModule) = moduleRef.set(WeakReference(module))

    fun detach() = moduleRef.set(null)

    fun opened(form: CardForm) {
        synchronized(openForms) { openForms.add(form) }
    }

    fun ended(form: CardForm) {
        synchronized(openForms) { openForms.remove(form) }
    }

    /**
     * A JavaScript error outside a render: a render error is caught by the bundle's own boundary,
     * which reports PM_FORM_ERROR or PM_FIELD_ERROR instead. React Native would throw this one on to
     * the app and end it, and stops the host's instance after it in any case. Every open form ends
     * instead, as [CardForm.close] ends it, and its onError says why.
     */
    private fun onJsError() {
        val forms = synchronized(openForms) { openForms.toList() }
        forms.forEach { it.hostStopped(HOST_STOPPED) }
    }

    /**
     * Reaches the bundle only once it has subscribed, which it does as it loads. A form
     * therefore holds its commands until its own root has been heard from.
     */
    fun send(command: WritableMap): Boolean {
        val module = moduleRef.get()?.get() ?: return false
        return try {
            module.sendCommand(command)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Boots the host, and with it the bundle, ahead of the first form. Idempotent. */
    fun warmUp() {
        try {
            reactHost.start()
        } catch (_: Exception) {
        }
    }

    /**
     * React Native runs JS timers, and so every `fetch`, only while the host is resumed. The
     * host follows [activity] the way the payments host does; see HyperReactRuntime.follow.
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

    /** Same construction as the payments host, over this SDK's entry file, bundle and package. */
    private fun createReactHost(application: Application): ReactHost {
        ReactNativeBootstrap.initialize(application)
        return createSdkReactHost(
            application,
            SdkHost.PAYMENT_METHODS,
            PaymentMethodsPackage(this@PaymentMethodsRuntime),
            onJsError = { onJsError() },
        )
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }

    companion object {
        private const val HOST_STOPPED = "The card form stopped: the Payment Methods SDK hit an error."

        @Volatile
        private var instance: PaymentMethodsRuntime? = null

        /** Created on first use and kept for the life of the process. */
        fun get(application: Application): PaymentMethodsRuntime =
            instance ?: synchronized(this) {
                instance ?: PaymentMethodsRuntime(application).also { instance = it }
            }
    }
}
