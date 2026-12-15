package io.hyperswitch.paymentsession

import android.app.Activity
import io.hyperswitch.react.InAppBrowserDismiss
import io.hyperswitch.redirect.RedirectEvent
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import java.lang.ref.WeakReference

/**
 * A redirect returns through RedirectActivity as a [RedirectEvent], and only HyperFragment and
 * HyperActivity turn that into the in-app browser's dismiss. Headless flows (saved payment
 * methods, wallet buttons) have neither on screen, so the tab stayed open and their confirm never
 * resolved. Each such flow owns one of these and does it for itself.
 *
 * It listens only while its owner awaits a result, and after every other subscriber. Whoever
 * hands a redirect over ends its delivery (see [InAppBrowserDismiss.dismiss]), so one reaches
 * this only when nothing on screen took it. The browser keeps one pending `openAuth` for the
 * whole process, whichever React host opened it, so the window in which this listens is the
 * only scoping available.
 */
internal class RedirectReturn(activity: Activity) {

    /** The Activity whose task holds the browser tab. Weak: the bus holds this while listening. */
    private val host = WeakReference(activity)

    @Synchronized
    fun await() {
        if (!EventBus.getDefault().isRegistered(this)) EventBus.getDefault().register(this)
    }

    @Synchronized
    fun release() {
        if (EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this)
    }

    @Subscribe(priority = -1)
    fun onEvent(event: RedirectEvent) {
        val activity = host.get() ?: return
        // Started from the Activity, as HyperFragment does, so it lands in the task holding the tab.
        InAppBrowserDismiss.dismiss(event) { activity }
    }
}
