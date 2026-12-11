package io.hyperswitch.react

import android.content.Context
import android.content.Intent
import android.util.Log
import io.hyperswitch.redirect.RedirectEvent
import org.greenrobot.eventbus.EventBus

/**
 * Hands a returning redirect to react-native-inappbrowser-reborn: its ChromeTabsDismissedEvent
 * resolves the pending `openAuth` with the redirect, and its dismiss intent closes the custom tab.
 * The library is reached by name, so code that compiles this module needs no compile-time
 * dependency on it; it is installed wherever the SDK's bundle runs.
 */
internal object InAppBrowserDismiss {

    private const val TAG = "InAppBrowserDismiss"

    /**
     * Posts the dismiss event for [event], then starts the dismiss intent from [context].
     *
     * Call it from the [RedirectEvent] subscriber itself: it ends the event's delivery there, so
     * a redirect is handed over once, by the first subscriber it reaches. Surfaces on screen
     * come first; a headless flow, subscribed after them, gets only what none of them took.
     */
    fun dismiss(event: RedirectEvent, context: () -> Context) {
        // Refused outside a subscriber's own call; the redirect is handed over all the same.
        runCatching { EventBus.getDefault().cancelEventDelivery(event) }
        try {
            val dismissed = Class.forName("com.proyecto26.inappbrowser.ChromeTabsDismissedEvent")
                .getConstructor(String::class.java, String::class.java, java.lang.Boolean::class.java)
                .newInstance(event.message, event.resultType, event.isError)
            EventBus.getDefault().post(dismissed)
            val manager = Class.forName("com.proyecto26.inappbrowser.ChromeTabsManagerActivity")
            val ctx = context()
            ctx.startActivity(manager.getMethod("createDismissIntent", Context::class.java).invoke(null, ctx) as Intent)
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "react-native-inappbrowser-reborn is unavailable; the redirect was not handed over", e)
        }
    }
}
