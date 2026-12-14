package io.hyperswitch.redirect

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import org.greenrobot.eventbus.EventBus

/**
 * Where the browser returns after a redirect (3DS, bank page) to `<applicationId>.hyperswitch://`.
 *
 * It has to stay exported for the browser to reach it, so it hands over only the exact URL shape
 * the SDK sets as its return URL, and only while a flow is waiting for one. The redirect is never
 * proof of a payment's outcome: the SDK fetches the payment's status from the server after it.
 */
class RedirectActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A copy the system restores has already handed its redirect over.
        if (savedInstanceState == null) handle(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handle(intent)
        finish()
    }

    /** Handles [intent] once, then drops it, so a resumed instance cannot hand it over again. */
    private fun handle(intent: Intent?) {
        val data = intent?.data
        setIntent(Intent())
        if (data == null || !isReturnUrl(data)) {
            if (data != null) Log.w(TAG, "Ignored a redirect that does not match the SDK's return URL")
            return
        }
        val eventBus = EventBus.getDefault()
        if (eventBus.hasSubscriberForEvent(RedirectEvent::class.java)) {
            eventBus.post(RedirectEvent(data.toString(), "cancel", false))
        }
    }

    /** `<applicationId>.hyperswitch://` with an optional query: no host, user info, path or fragment. */
    private fun isReturnUrl(uri: Uri): Boolean =
        uri.isHierarchical &&
            uri.scheme.equals("$packageName.hyperswitch", ignoreCase = true) &&
            uri.host.isNullOrEmpty() &&
            uri.userInfo == null &&
            uri.path.let { it.isNullOrEmpty() || it == "/" } &&
            uri.fragment == null

    private companion object {
        const val TAG = "RedirectActivity"
    }
}

class RedirectEvent(val message: String?, val resultType: String, val isError: Boolean)
