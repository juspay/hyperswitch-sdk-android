package io.hyperswitch.redirect

import android.app.Activity
import android.content.Intent
import org.greenrobot.eventbus.EventBus

class RedirectActivity : Activity() {
    override fun onResume() {
        super.onResume()
        val data = intent.data
        val eventBus = EventBus.getDefault()
        if (data != null &&
            data.scheme.equals("$packageName.hyperswitch", ignoreCase = true) &&
            eventBus.hasSubscriberForEvent(RedirectEvent::class.java)
        ) {
            eventBus.post(RedirectEvent(data.toString(), "cancel", false))
        }
        finish()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

class RedirectEvent(val message: String?, val resultType: String, val isError: Boolean)
