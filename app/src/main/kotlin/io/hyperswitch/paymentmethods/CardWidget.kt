package io.hyperswitch.paymentmethods

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.runtime.ReactSurfaceImpl
import com.facebook.react.runtime.ReactSurfaceView
import com.proyecto26.inappbrowser.ChromeTabsDismissedEvent
import com.proyecto26.inappbrowser.ChromeTabsManagerActivity
import io.hyperswitch.BuildConfig
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.paymentsession.LaunchOptions
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.react.ReactNativeController
import io.hyperswitch.react.SurfaceOwners
import io.hyperswitch.react.parsePaymentResult
import io.hyperswitch.redirect.RedirectEvent
import io.hyperswitch.sdk.PaymentSession
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.json.JSONArray
import org.json.JSONObject

/**
 * The payments side of a card form that pays: hyperswitch-client-core's CardWidget, a React
 * root on the payments host that draws nothing. It opens the form's hosted form with the
 * payment's vault (through HyperVaultRelayModule), and on each confirm tokenizes it, confirms
 * the payment and runs 3DS.
 *
 * Like a payment widget it is driven by a `widgetConfirm` attempt on its props and answers on
 * HyperModule's widget channels, which find it by its root tag. Its root joins the window as a
 * 1x1 view off screen: the bundle draws its tree only once SafeAreaProvider has measured
 * insets, which a view does only while attached.
 */
internal class CardWidget(
    private val activity: Activity,
    private val form: CardForm,
    hyperswitchConfiguration: HyperswitchBaseConfiguration,
    private val session: PaymentSession,
    configuration: CardForm.Configuration,
) {

    private val runtime = ReactNativeController.run {
        initialize(activity.application)
        runtime
    }

    private val launchOptions: Bundle =
        LaunchOptions(activity.applicationContext, BuildConfig.VERSION_NAME, hyperswitchConfiguration)
            .getBundle(
                /* client-core reads the Netcetera key for native 3DS from the root's
                   `configuration`, as it does for the payment sheet's. */
                configuration = Bundle().apply {
                    configuration.netceteraSDKApiKey?.let { putString("netceteraSDKApiKey", it) }
                },
                type = WIDGET_TYPE,
                sessionConfig = PaymentSessionConfiguration(session.getSdkAuthorization()),
            )
            .apply {
                getBundle("props")?.let { props ->
                    props.putBundle("cardForm", Bundle().apply {
                        putString("formId", form.formId)
                        configuration.locale?.let { putString("locale", it) }
                    })
                    session.sessionTag?.let { props.getBundle("sdkParams")?.putInt("sessionTag", it) }
                }
            }

    private var surface: ReactSurfaceImpl? = null
    private var view: ReactSurfaceView? = null
    /** The latest widgetConfirm attempt; [pending], when set, waits on this one. */
    private var attempt = 0
    private var pending: ((PaymentResult) -> Unit)? = null

    init {
        runtime.follow(activity)

        val surface = ReactSurfaceImpl(activity, COMPONENT_NAME, launchOptions)
        val view = ReactSurfaceView(activity, surface).apply {
            layoutParams = ViewGroup.LayoutParams(1, 1)
            translationX = -9999f
            translationY = -9999f
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        SurfaceOwners.attach(view, this)
        surface.attachView(view)
        surface.attach(runtime.reactHost)
        activity.findViewById<ViewGroup>(android.R.id.content)?.addView(view)
        surface.start()
        this.surface = surface
        this.view = view
    }

    /**
     * Pays once: a second confirm while one runs is refused at once, and so is one while the
     * session updates its intent, which would pay the payment being replaced (as
     * HyperswitchElement refuses it). Main thread.
     */
    fun confirm(callback: (PaymentResult) -> Unit) {
        val surface = surface
        val props = launchOptions.getBundle("props")
        when {
            pending != null -> callback(failed("confirm_in_progress", "A payment is already in progress for this card form."))
            surface == null || props == null -> callback(failed("form_unavailable", "The card form was closed."))
            session.isClosed -> callback(failed("SESSION_CLOSED", "The payment session was closed"))
            session.isUpdatingIntent -> callback(failed("UPDATE_IN_PROGRESS", "An intent update is in progress; confirm after it completes"))
            else -> {
                syncCredentials(props)
                pending = callback
                attempt += 1
                props.putBundle("widgetConfirm", Bundle().apply { putInt("attempt", attempt) })
                watchRedirects(true)
                surface.updateInitProps(launchOptions)
            }
        }
    }

    /**
     * Brings the props up to date with the session before a confirm. updateInitProps replaces
     * the root's props whole, so the credentials read at start would send a form that followed
     * an intent update back to the payment it opened with (HyperswitchElement syncs the same way).
     */
    private fun syncCredentials(props: Bundle) {
        props.putBundle("paymentSessionConfig", PaymentSessionConfiguration(session.getSdkAuthorization()).toBundle())
        session.sessionTag?.let { props.getBundle("sdkParams")?.putInt("sessionTag", it) }
    }

    /**
     * The widget's confirm outcome (HyperModule.notifyWidgetPaymentResult), as JSON. Main thread.
     * A result names the attempt it answers; one naming another attempt is a late reply to an
     * earlier confirm and is dropped, so it cannot settle this one. A result without an attempt
     * (an older bundle, or `widget_not_ready`) answers the pending confirm, as before.
     */
    fun onResult(resultJson: String) {
        val callback = pending ?: return
        val answers = try {
            JSONObject(resultJson).let { if (it.has("attempt")) it.optInt("attempt", -1) else null }
        } catch (_: Exception) {
            null
        }
        if (answers != null && answers != attempt) return
        pending = null
        watchRedirects(false)
        callback(parsePaymentResult(resultJson))
    }

    /**
     * A browser 3DS or redirect comes back through RedirectActivity, which posts a
     * [RedirectEvent]. HyperActivity and HyperFragment hand it to the in-app browser as its
     * dismissal, with the return URL, and close the tab; with only a card form on screen neither
     * exists, so the widget does the same while its confirm is pending.
     */
    @Subscribe
    fun onRedirect(event: RedirectEvent) {
        if (pending == null) return
        EventBus.getDefault().post(ChromeTabsDismissedEvent(event.message, event.resultType, event.isError))
        activity.startActivity(ChromeTabsManagerActivity.createDismissIntent(activity))
    }

    private fun watchRedirects(watch: Boolean) {
        val bus = EventBus.getDefault()
        if (watch && !bus.isRegistered(this)) bus.register(this)
        if (!watch && bus.isRegistered(this)) bus.unregister(this)
    }

    /** An event from the widget (HyperModule.emitPaymentEvent): only `error` concerns the form. */
    fun onEvent(eventType: String, payload: ReadableMap) {
        if (eventType != "error") return
        val message = if (payload.hasKey("message") && !payload.isNull("message")) payload.getString("message") else null
        form.onWidgetError(message ?: "The card form cannot pay.")
    }

    /** HyperVaultRelay: open the form with the payment's vault. Main thread. */
    fun openVaultForm(descriptorJson: String) {
        val descriptor = try {
            JSONObject(descriptorJson)
        } catch (_: Exception) {
            return
        }
        if (descriptor.optString("formId") != form.formId) return
        form.openForm(bundleOf(descriptor))
    }

    /** HyperVaultRelay: tokenize the form; [reply] gets its PM_COMMAND_RESULT payload as JSON. */
    fun tokenizeVaultForm(formId: String, reply: (String) -> Unit) {
        if (formId != form.formId) {
            reply(JSONObject(mapOf("ok" to false, "message" to "No card form \"$formId\" belongs to this widget.")).toString())
            return
        }
        form.tokenizeForWidget(reply)
    }

    /**
     * Ends the widget. A confirm still pending was already handed to the bundle, which may have
     * confirmed it, so it is answered `unknown_outcome` (the code client-core uses), never as a
     * failure the merchant would retry.
     */
    fun stop() {
        watchRedirects(false)
        view?.let {
            SurfaceOwners.attach(it, null)
            (it.parent as? ViewGroup)?.removeView(it)
        }
        surface?.stop()
        surface?.detach()
        surface = null
        view = null
        pending?.let {
            pending = null
            it(failed("unknown_outcome", "The payment's outcome is not known. Check its status before trying again."))
        }
    }

    private fun failed(code: String, message: String) =
        PaymentResult.Failed(Throwable(message).apply { initCause(Throwable(code)) })

    private fun bundleOf(json: JSONObject): Bundle = Bundle().apply {
        for (key in json.keys()) {
            when (val value = json.opt(key)) {
                null, JSONObject.NULL -> {}
                is JSONObject -> putBundle(key, bundleOf(value))
                is JSONArray -> putSerializable(key, ArrayList(List(value.length()) { value.opt(it) }))
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Number -> putDouble(key, value.toDouble())
                else -> putString(key, value.toString())
            }
        }
    }

    private companion object {
        const val COMPONENT_NAME = "hyperSwitch"
        const val WIDGET_TYPE = "card"
    }
}
