package io.hyperswitch.paymentmethods

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.UiThreadUtil
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentmethods.react.PaymentMethodsEventTarget
import io.hyperswitch.paymentmethods.react.PaymentMethodsProtocol
import io.hyperswitch.paymentmethods.react.PaymentMethodsRuntime
import io.hyperswitch.paymentsession.HeadlessSurface
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONException

/**
 * One card form. It hands out its fields as views to place anywhere; they are one form
 * because this object made them, with nothing to link or register. Fields declared in a
 * layout join it through [bind]. The card lives until [close], which the Activity's
 * destruction calls for you. Use from the main thread.
 */
class CardForm internal constructor(
    private val activity: Activity,
    hyperswitchConfiguration: HyperswitchBaseConfiguration,
    sessionConfiguration: PaymentMethodSessionConfiguration,
    configuration: Configuration,
) {

    data class Configuration(
        /** Above the session's appearance, below each field's own styles. */
        val appearance: Appearance? = null,
        /** Opt every field out of the default styling. A field's own option wins. */
        val unstyled: Boolean? = null,
        /** How long a [tokenize] made before the form is ready waits for it. Default 10 seconds. */
        val readyTimeoutMs: Long? = null,
    )

    enum class Status { INITIALIZING, READY, TOKENIZING, ERROR }

    /** The fields can take input and [tokenize] can run. */
    var onReady: (() -> Unit)? = null
    var onChange: ((CardFormState) -> Unit)? = null

    /** The form cannot work: the session was refused, or its vault cannot be shown here. */
    var onError: ((CardFormError) -> Unit)? = null

    /** The latest card-free snapshot, or null before the first field has reported. */
    var state: CardFormState? = null
        private set

    val isReady: Boolean get() = phase is Phase.Ready

    val status: Status
        get() = when {
            phase is Phase.Failed -> Status.ERROR
            tokenizing?.commandId != null -> Status.TOKENIZING
            phase is Phase.Ready -> Status.READY
            else -> Status.INITIALIZING
        }

    internal val formId: String = UUID.randomUUID().toString()
    internal val runtime = PaymentMethodsRuntime.get(activity.application)

    private sealed interface Phase {
        data object Opening : Phase
        data object Ready : Phase
        data class Failed(val message: String) : Phase
    }

    private var phase: Phase = Phase.Opening
    private val readyTimeoutMs = configuration.readyTimeoutMs ?: DEFAULT_READY_TIMEOUT_MS

    /** What every field of this form starts from; a field's own options are laid over it. */
    private val fieldDefaults = CardFieldOptions(unstyled = configuration.unstyled)

    /** Commands reach the bundle only once it listens, which the form's first word proves. */
    private val whenSettled = mutableListOf<() -> Unit>()

    /**
     * The one tokenize in flight. Calls made while it runs join it and get its result. Before the
     * form is ready it waits, with no command id, for up to [readyTimeoutMs].
     */
    private class Tokenizing(val providerData: String?) {
        var commandId: String? = null
        val callbacks = mutableListOf<(TokenizeResult) -> Unit>()
        lateinit var timeout: Runnable
    }

    private var tokenizing: Tokenizing? = null

    /** Its own fields, so that [close] can end their screens too. Not a lookup of any kind. */
    private val fields = mutableListOf<WeakReference<CardFieldView>>()
    private var surface: HeadlessSurface?
    private var closed = false

    /** What the bundle says about this form lands here. Held by the form, so it lasts as long. */
    private val events = PaymentMethodsEventTarget(::onEvent)

    init {
        runtime.follow(activity)

        val appearance = configuration.appearance?.over(sessionConfiguration.appearance)
            ?: sessionConfiguration.appearance
        val props = wireOf(
            "type" to PaymentMethodsProtocol.FORM_TYPE,
            "protocolVersion" to PaymentMethodsProtocol.VERSION,
            "formId" to formId,
            "vaultDetails" to sessionConfiguration.vaultDetails.toWire(),
            "appearance" to appearance?.toWire()?.takeIf { it.isNotEmpty() },
            "locale" to sessionConfiguration.locale,
            "readyTimeoutMs" to configuration.readyTimeoutMs,
        ).toBundle().apply {
            putBundle("hyper", hyperswitchConfiguration.toBundle())
        }

        /* A root that never joins a window. Stopping it is what ends the form in the bundle. */
        surface = HeadlessSurface.start(
            activity.applicationContext,
            runtime.reactHost,
            Bundle().apply { putBundle("props", props) },
            owner = events,
            moduleName = PaymentMethodsProtocol.FORM_COMPONENT,
        )
        /* SurfaceOwners keeps owners weakly, and nothing reads `events` again, so R8 removes the field in
           release builds: the target would be collected and every form event dropped. The running surface
           holds it instead. */
        surface?.hold(events)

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

    /** A field asked for after [close] shows nothing, as a closed form's fields do. */
    private fun field(elementType: CardElementType, options: CardFieldOptions, context: Context): CardFieldView =
        CardFieldView(context, this, elementType, options.over(fieldDefaults), start = !closed)
            .also { if (!closed) keep(it) }

    /**
     * One field of each kind, as the bundle keeps them (a fragment whose view is recreated makes a
     * new one): the newer field takes over and the older one goes blank, so no command goes to a
     * field the shopper no longer sees.
     */
    private fun keep(field: CardFieldView) {
        fields.removeAll { ref ->
            val other = ref.get()
            val replaced = other != null && other !== field && other.elementType == field.elementType
            if (replaced) other?.stop()
            other == null || replaced
        }
        fields.add(WeakReference(field))
    }

    /**
     * Makes fields declared in a layout (`<io.hyperswitch.paymentmethods.CardFieldView>`) part of
     * this form. Until then they show nothing. A field already in this form is left as it is; one
     * in another form is refused. A field of a kind the form already has replaces the older one,
     * which goes blank.
     */
    fun bind(vararg fields: CardFieldView) = onMain {
        if (closed) return@onMain
        fields.forEach { field ->
            if (field.bindTo(this, fieldDefaults)) keep(field)
        }
    }

    // Tokenize

    /**
     * Sends the card to the vault and returns its token. Never throws: a card that cannot be
     * tokenized is a [TokenizeResult.Failure], and the fields show why. [providerData] is passed
     * to the vault's own tokenize call; the Hyperswitch vault needs none. It must hold only JSON
     * values (a map, list, string, boolean or finite number), or the call fails with
     * `invalid_provider_data`.
     *
     * A call made while another is running joins it and gets its result: its own [providerData]
     * is not used. With VGS, a second call with a different `routeId` gets the first call's
     * result, so wait for one call to finish before making one that needs other provider data.
     */
    @JvmSynthetic
    suspend fun tokenize(providerData: Map<String, Any?>? = null): TokenizeResult =
        suspendCancellableCoroutine { continuation ->
            tokenize(providerData) { if (continuation.isActive) continuation.resume(it) }
        }

    @JvmOverloads
    fun tokenize(providerData: Map<String, Any?>? = null, callback: (TokenizeResult) -> Unit) = onMain {
        (phase as? Phase.Failed)?.let {
            callback(TokenizeResult.Failure(TokenizeError.local("form_unavailable", it.message)))
            return@onMain
        }
        /* Written out before anything waits on it: a value JSON cannot hold fails this call alone,
           never a request already marked as running. */
        val providerJson = try {
            providerData?.let { jsonOf(it).toString() }
        } catch (error: IllegalArgumentException) {
            callback(TokenizeResult.Failure(TokenizeError.local("invalid_provider_data", "providerData: ${error.message}")))
            return@onMain
        } catch (error: JSONException) {
            callback(TokenizeResult.Failure(TokenizeError.local("invalid_provider_data", "providerData: ${error.message}")))
            return@onMain
        }
        /* Concurrent calls share one request and its result. */
        tokenizing?.let {
            it.callbacks.add(callback)
            return@onMain
        }
        val next = Tokenizing(providerJson).also { it.callbacks.add(callback) }
        next.timeout = Runnable {
            if (tokenizing === next && next.commandId == null) {
                finish(
                    next,
                    TokenizeResult.Failure(
                        TokenizeError(TokenizeError.Kind.API, "sdk_not_ready", "The card form was not ready in time.")
                    ),
                )
            }
        }
        tokenizing = next
        if (phase is Phase.Ready) start(next) else UiThreadUtil.runOnUiThread(next.timeout, readyTimeoutMs)
    }

    /** Ends the form and clears the card. Its fields go blank. Safe to call more than once. */
    fun close() = onMain {
        closed = true
        surface?.stop()
        surface = null
        fields.forEach { it.get()?.stop() }
        fields.clear()
        /* A ready form is over too: its screen is gone, so nothing sent to it would be answered. */
        val closedPhase = Phase.Failed("The card form was closed.")
        when (phase) {
            Phase.Opening -> settle(closedPhase)
            Phase.Ready -> phase = closedPhase
            is Phase.Failed -> Unit
        }
        tokenizing?.let {
            finish(it, TokenizeResult.Failure(TokenizeError.local("form_unavailable", "The card form was closed.")))
        }
    }

    // Internal

    internal fun send(fieldCommand: String, elementType: CardElementType) = onMain {
        whenFormSettles {
            if (phase is Phase.Ready) send(UUID.randomUUID().toString(), fieldCommand, elementType)
        }
    }

    /**
     * A field's options changed after it started. They go as a command, never as new screen
     * props: React Native logs every props update, release builds included, and the options can
     * hold a saved card's token.
     */
    internal fun sendUpdate(elementType: CardElementType, options: CardFieldOptions) = onMain {
        whenFormSettles {
            if (phase is Phase.Ready) {
                send(UUID.randomUUID().toString(), "update", elementType, options = options.toWire().toJson())
            }
        }
    }

    private fun start(next: Tokenizing) {
        UiThreadUtil.removeOnUiThread(next.timeout)
        val commandId = UUID.randomUUID().toString()
        next.commandId = commandId
        /* No screen to send it to: answer now rather than wait for a reply that cannot come. */
        if (!send(commandId, "tokenize", null, providerData = next.providerData)) {
            finish(next, TokenizeResult.Failure(TokenizeError.local("form_unavailable", "The card form was closed.")))
        }
    }

    private fun finish(done: Tokenizing, result: TokenizeResult) {
        UiThreadUtil.removeOnUiThread(done.timeout)
        if (tokenizing === done) tokenizing = null
        done.callbacks.toList().forEach { it(result) }
    }

    private fun send(
        commandId: String,
        name: String,
        elementType: CardElementType?,
        providerData: String? = null,
        options: String? = null,
    ): Boolean {
        val rootTag = surface?.rootTag ?: return false
        runtime.send(
            Arguments.createMap().apply {
                putInt("rootTag", rootTag)
                putString("formId", formId)
                putString("commandId", commandId)
                putString("name", name)
                elementType?.let { putString("elementType", it.wire) }
                providerData?.let { putString("providerData", it) }
                options?.let { putString("options", it) }
            }
        )
        return true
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
        val pending = tokenizing ?: return
        when (next) {
            is Phase.Ready -> if (pending.commandId == null) start(pending)
            is Phase.Failed ->
                finish(pending, TokenizeResult.Failure(TokenizeError.local("form_unavailable", next.message)))
            Phase.Opening -> Unit
        }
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
                val pending = tokenizing ?: return
                if (pending.commandId == null || pending.commandId != payload["commandId"]) return
                finish(pending, tokenizeResultOf(payload))
            }
        }
    }

    /**
     * A view has no moment at which it is known to be gone for good, and nothing else would
     * end the form, so the Activity's end does. The registration also keeps this form alive
     * for the Activity's life, so dropping your own reference does not strand a running form.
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
        if (UiThreadUtil.isOnUiThread()) block() else UiThreadUtil.runOnUiThread(block)
    }

    private companion object {
        const val DEFAULT_READY_TIMEOUT_MS = 10_000L
    }
}
