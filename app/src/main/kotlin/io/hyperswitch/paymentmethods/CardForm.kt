package io.hyperswitch.paymentmethods

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentmethods.react.PaymentMethodsEventTarget
import io.hyperswitch.paymentmethods.react.PaymentMethodsProtocol
import io.hyperswitch.paymentmethods.react.PaymentMethodsRuntime
import io.hyperswitch.paymentsession.HeadlessSurface
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.sdk.PaymentSession
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

/**
 * One card form. It hands out its fields as views to place anywhere; they are one form
 * because this object made them, with nothing to link or register. The card lives until
 * [close], which the Activity's destruction calls for you. Use from the main thread.
 *
 * A form from a payment method session saves the card with [tokenize]; a form from
 * [io.hyperswitch.sdk.Elements.createCardForm] pays with it, with [confirmPayment].
 */
class CardForm internal constructor(
    private val activity: Activity,
    hyperswitchConfiguration: HyperswitchBaseConfiguration,
    private val purpose: Purpose,
    configuration: Configuration,
) {

    /**
     * Released as `data class Configuration(val locale: String? = null)`. It stays binary-compatible
     * with that: the same constructor (with its default), `copy(locale)`, `component1()`, `equals`,
     * `hashCode` and `toString`, so apps compiled against it keep working. It is a plain class now
     * so that `copy(locale = …)` keeps the Netcetera key (a data class's copy only carries its
     * constructor properties).
     */
    class Configuration(val locale: String? = null) {
        /**
         * The Netcetera 3DS SDK key, as [io.hyperswitch.paymentsheet.PaymentSheet.Configuration]
         * takes it. Only a form that pays uses it, for 3DS without a browser; without it such a
         * payment cannot run its native 3DS.
         */
        var netceteraSDKApiKey: String? = null
            private set

        constructor(locale: String?, netceteraSDKApiKey: String?) : this(locale) {
            this.netceteraSDKApiKey = netceteraSDKApiKey
        }

        operator fun component1(): String? = locale

        /** Changes the locale and keeps the Netcetera key. */
        fun copy(locale: String? = this.locale): Configuration = Configuration(locale, netceteraSDKApiKey)

        fun copy(locale: String?, netceteraSDKApiKey: String?): Configuration =
            Configuration(locale, netceteraSDKApiKey)

        override fun equals(other: Any?): Boolean =
            other is Configuration && other.locale == locale && other.netceteraSDKApiKey == netceteraSDKApiKey

        override fun hashCode(): Int = 31 * (locale?.hashCode() ?: 0) + (netceteraSDKApiKey?.hashCode() ?: 0)

        /* The key is a secret: never in a log line. */
        override fun toString(): String =
            "Configuration(locale=$locale, netceteraSDKApiKey=${if (netceteraSDKApiKey == null) "null" else "set"})"
    }

    internal sealed interface Purpose {
        /** Saves a card: the form opens on the payment method session. */
        data class Save(val session: PaymentMethodSessionConfiguration) : Purpose

        /** Pays: the payment's CardWidget opens the form with the payment's vault. */
        class Pay(val session: PaymentSession) : Purpose
    }

    /** The fields can take input; [tokenize] or [confirmPayment] can run. */
    var onReady: (() -> Unit)? = null
    var onChange: ((CardFormState) -> Unit)? = null

    /** The form cannot work: the session was refused, or its vault cannot be shown here. */
    var onError: ((CardFormError) -> Unit)? = null

    /** The latest card-free snapshot, or null before the first field has reported. */
    var state: CardFormState? = null
        private set

    val isReady: Boolean get() = phase is Phase.Ready

    internal val formId: String = UUID.randomUUID().toString()
    internal val runtime = PaymentMethodsRuntime.get(activity.application)

    private sealed interface Phase {
        data object Opening : Phase
        data object Ready : Phase
        data class Failed(val message: String) : Phase
    }

    private var phase: Phase = Phase.Opening
    private var closed = false

    /** Closed by its session (Elements.close): a confirm is refused as the session's. */
    private var sessionClosed = false

    internal val isClosed: Boolean get() = closed

    /** Commands reach the bundle only once it listens, which the form's first word proves. */
    private val whenSettled = mutableListOf<() -> Unit>()
    private var pendingTokenize: PendingTokenize? = null

    private class PendingTokenize(
        val commandId: String,
        val onRefused: (Pair<String, String>) -> Unit,
        val onResult: (Map<String, Any?>) -> Unit,
    )

    /** Its own fields, so that [close] can end their screens too. Not a lookup of any kind. */
    private val fields = mutableListOf<WeakReference<CardFieldView>>()
    private var surface: HeadlessSurface? = null

    /** The payments side of a form that pays; null for a form that saves. */
    private var widget: CardWidget? = null

    /** What the bundle says about this form lands here. Held by the form, so it lasts as long. */
    private val events = PaymentMethodsEventTarget(::onEvent)

    init {
        runtime.follow(activity)

        when (purpose) {
            is Purpose.Save -> surface = startForm(
                Bundle().apply {
                    putString("type", PaymentMethodsProtocol.FORM_TYPE)
                    putInt("protocolVersion", PaymentMethodsProtocol.VERSION)
                    putString("formId", formId)
                    putBundle("hyper", hyperswitchConfiguration.toBundle())
                    putString("sdkAuthorization", purpose.session.sdkAuthorization)
                    configuration.locale?.let { putString("locale", it) }
                }
            )

            /* The form opens once the widget knows the payment's vault (openForm). */
            is Purpose.Pay -> {
                runtime.warmUp()
                widget = CardWidget(activity, this, hyperswitchConfiguration, purpose.session, configuration)
            }
        }

        closeWith(activity)
    }

    // Fields

    fun cardNumberField(options: CardFieldOptions = CardFieldOptions(), context: Context = activity) =
        field(CardElementType.CARD_NUMBER, options, context)

    fun cardExpiryField(options: CardFieldOptions = CardFieldOptions(), context: Context = activity) =
        field(CardElementType.CARD_EXPIRY, options, context)

    fun cardCvcField(options: CardFieldOptions = CardFieldOptions(), context: Context = activity) =
        field(CardElementType.CARD_CVC, options, context)

    fun cardholderNameField(options: CardFieldOptions = CardFieldOptions(), context: Context = activity) =
        field(CardElementType.CARDHOLDER_NAME, options, context)

    private fun field(elementType: CardElementType, options: CardFieldOptions, context: Context): CardFieldView =
        CardFieldView(context, this, elementType, options).also { fields.add(WeakReference(it)) }

    // Tokenize

    /**
     * Sends the card to the vault and returns its token. Never throws: a card that cannot be
     * tokenized is a [TokenizeResult.Failure], and the fields show why.
     */
    @JvmSynthetic
    suspend fun tokenize(): TokenizeResult = suspendCancellableCoroutine { continuation ->
        tokenize { if (continuation.isActive) continuation.resume(it) }
    }

    fun tokenize(callback: (TokenizeResult) -> Unit) = onMain {
        if (purpose is Purpose.Pay) {
            callback(
                TokenizeResult.Failure(
                    TokenizeError.local(
                        "unsupported_on_surface",
                        "tokenize() is not available on the payments surface — use confirmPayment()",
                    )
                )
            )
            return@onMain
        }
        command(
            onRefused = { (code, message) -> callback(TokenizeResult.Failure(TokenizeError.local(code, message))) },
            onResult = { payload -> callback(tokenizeResultOf(payload)) },
        )
    }

    // Confirm

    /**
     * Pays with the card: the vault tokenizes it, the payment is confirmed with the token and
     * 3DS runs if the payment needs it. Never throws: a payment that does not complete is a
     * [PaymentResult.Failed] whose cause names its code. `unknown_outcome` means the form closed
     * (or the outcome could not be read) after the payment was sent: check its status before
     * trying again. `SESSION_CLOSED` means [io.hyperswitch.sdk.Elements.close] ended the form.
     */
    @JvmSynthetic
    suspend fun confirmPayment(): PaymentResult = suspendCancellableCoroutine { continuation ->
        confirmPayment { if (continuation.isActive) continuation.resume(it) }
    }

    fun confirmPayment(callback: (PaymentResult) -> Unit) = onMain {
        val widget = widget
        when {
            purpose !is Purpose.Pay -> callback(
                failed("unsupported_on_surface", "confirmPayment() is not available on the vault surface — use tokenize()")
            )

            sessionClosed -> callback(failed("SESSION_CLOSED", "The payment session was closed"))
            widget == null -> callback(failed("form_unavailable", "The card form was closed."))
            else -> widget.confirm(callback)
        }
    }

    /** Ends the form and clears the card. Its fields go blank. Safe to call more than once. */
    fun close() = onMain {
        closed = true
        widget?.stop()
        widget = null
        surface?.stop()
        surface = null
        fields.forEach { it.get()?.stop() }
        fields.clear()
        settle(Phase.Failed("The card form was closed."))
        pendingTokenize?.onRefused?.invoke("form_unavailable" to "The card form was closed.")
        pendingTokenize = null
    }

    // Internal

    /** Elements.close(): the session this form pays for has ended, and the form ends with it. */
    internal fun closeForSession() = onMain {
        sessionClosed = true
        close()
    }

    internal fun send(fieldCommand: String, elementType: CardElementType) = onMain {
        whenFormSettles {
            if (phase is Phase.Ready) send(UUID.randomUUID().toString(), fieldCommand, elementType)
        }
    }

    /**
     * The widget has the payment's vault: open the form with it, or replace the form. A tokenize
     * the old form was running can no longer answer, so it fails now instead of waiting forever.
     */
    internal fun openForm(descriptor: Bundle) = onMain {
        if (closed) return@onMain
        surface?.stop()
        pendingTokenize?.let {
            pendingTokenize = null
            it.onRefused("form_unavailable" to "The card form was reopened while it was tokenizing.")
        }
        phase = Phase.Opening
        surface = startForm(descriptor)
    }

    /** The widget's tokenize: [reply] gets the bundle's PM_COMMAND_RESULT payload as JSON, unread. */
    internal fun tokenizeForWidget(reply: (String) -> Unit) = onMain {
        command(
            onRefused = { (_, message) -> reply(JSONObject(mapOf("ok" to false, "message" to message)).toString()) },
            onResult = { payload -> reply(JSONObject(payload).toString()) },
        )
    }

    /** The widget cannot pay with this form; the form says why. */
    internal fun onWidgetError(message: String) {
        settle(Phase.Failed(message))
        onError?.invoke(CardFormError(message))
    }

    private fun startForm(props: Bundle): HeadlessSurface =
        /* A root that never joins a window. Stopping it is what ends the form in the bundle. */
        HeadlessSurface.start(
            activity.applicationContext,
            runtime.reactHost,
            Bundle().apply { putBundle("props", props) },
            owner = events,
            moduleName = PaymentMethodsProtocol.FORM_COMPONENT,
        )

    /** Runs the form's `tokenize` command once the form has settled; one at a time. */
    private fun command(onRefused: (Pair<String, String>) -> Unit, onResult: (Map<String, Any?>) -> Unit) {
        whenFormSettles {
            val failed = phase as? Phase.Failed
            when {
                failed != null -> onRefused("form_unavailable" to failed.message)
                pendingTokenize != null -> onRefused("tokenize_in_progress" to "This form is already tokenizing.")
                else -> {
                    val commandId = UUID.randomUUID().toString()
                    pendingTokenize = PendingTokenize(commandId, onRefused, onResult)
                    send(commandId, "tokenize", null)
                }
            }
        }
    }

    private fun send(commandId: String, name: String, elementType: CardElementType?) {
        val rootTag = surface?.rootTag ?: return
        runtime.send(
            Arguments.createMap().apply {
                putInt("rootTag", rootTag)
                putString("formId", formId)
                putString("commandId", commandId)
                putString("name", name)
                elementType?.let { putString("elementType", it.wire) }
            }
        )
    }

    private fun whenFormSettles(work: () -> Unit) {
        if (phase is Phase.Opening) whenSettled.add(work) else work()
    }

    private fun settle(next: Phase) {
        if (phase !is Phase.Opening) return
        phase = next
        val waiting = whenSettled.toList()
        whenSettled.clear()
        waiting.forEach { it() }
    }

    private fun onEvent(name: String, payload: Map<String, Any?>) {
        when (name) {
            PaymentMethodsProtocol.FORM_READY -> {
                settle(Phase.Ready)
                onReady?.invoke()
            }

            PaymentMethodsProtocol.FORM_CHANGE -> {
                val next = CardFormState.from(payload)
                if (next == state) return
                state = next
                onChange?.invoke(next)
            }

            PaymentMethodsProtocol.FORM_ERROR -> {
                val message = payload["message"] as? String ?: "The card form could not be shown."
                settle(Phase.Failed(message))
                onError?.invoke(CardFormError(message))
            }

            PaymentMethodsProtocol.COMMAND_RESULT -> {
                val pending = pendingTokenize ?: return
                if (pending.commandId != payload["commandId"]) return
                pendingTokenize = null
                pending.onResult(payload)
            }
        }
    }

    private fun failed(code: String, message: String) =
        PaymentResult.Failed(Throwable(message).apply { initCause(Throwable(code)) })

    /**
     * A view has no moment at which it is known to be gone for good, and nothing else would
     * end the form, so the Activity's end does. The registration also keeps this form alive
     * for the Activity's life, so dropping your own reference does not strand a running form.
     *
     * A configuration change (rotation) ends it too: the form belongs to this Activity instance
     * (its widget's root sits in this window, the hosts follow this instance's lifecycle, and the
     * payment session closes with it), so it cannot outlive it. A confirm pending then is
     * answered `unknown_outcome`.
     */
    private fun closeWith(activity: Activity) {
        if (activity is LifecycleOwner) {
            activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) = close()
            })
        } else {
            activity.application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityDestroyed(destroyed: Activity) {
                    if (destroyed !== activity) return
                    close()
                    activity.application.unregisterActivityLifecycleCallbacks(this)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
                override fun onActivityStarted(activity: Activity) {}
                override fun onActivityResumed(activity: Activity) {}
                override fun onActivityPaused(activity: Activity) {}
                override fun onActivityStopped(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            })
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }
}
