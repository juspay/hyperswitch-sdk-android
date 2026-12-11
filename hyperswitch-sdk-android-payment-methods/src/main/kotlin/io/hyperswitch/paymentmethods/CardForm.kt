package io.hyperswitch.paymentmethods

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.annotation.ColorInt
import androidx.annotation.FontRes
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.UiThreadUtil
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.paymentmethods.react.PaymentMethodsEventTarget
import io.hyperswitch.paymentmethods.react.PaymentMethodsProtocol
import io.hyperswitch.paymentmethods.react.PaymentMethodsRuntime
import io.hyperswitch.paymentsession.HeadlessSurface
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * One card form. Its fields are [CardFieldView]s that [bind] makes part of it. The card lives
 * until [close], which the Activity's destruction calls for you. Use from the main thread.
 */
class CardForm internal constructor(
    private val activity: Activity,
    hyperswitchConfiguration: HyperswitchBaseConfiguration,
    sessionConfiguration: PaymentMethodSessionConfiguration,
    configuration: Configuration,
) {

    data class Configuration(
        /** Describes the appearance of the fields. A value set here overrides the session's. */
        val appearance: Appearance? = null,
        /** Opt every field out of the default styling. A field's own option wins. */
        val unstyled: Boolean? = null,
        /** How long a [tokenize] made before the form is ready waits for it. Default 10 seconds. */
        val readyTimeoutMs: Long? = null,
    )

    /**
     * Describes the appearance of the fields of a card form. Precedence, lowest first: the
     * session's appearance, the [Configuration]'s, [fields] for the field's type, then the
     * field's own [CardFieldOptions.styles].
     */
    data class Appearance(
        /** Describes the colors used while the system is in light mode. */
        val colorsLight: Colors? = null,
        /** Describes the colors used while the system is in dark mode. */
        val colorsDark: Colors? = null,
        /** Describes the appearance of shapes. */
        val shapes: Shapes? = null,
        /** Describes the typography used for text. */
        val typography: Typography? = null,
        /** The label behaviour of every field. */
        val labels: CardFieldOptions.LabelBehavior? = null,
        /** The style of every field's outer view. */
        val container: ContainerStyle? = null,
        /** The style of every field's text. */
        val input: InputStyle? = null,
        /** The styles of one type of field. They override [container] and [input]. */
        val fields: Map<CardElementType, FieldStyles> = emptyMap(),
    ) {
        internal fun toWire(fontFamily: (Int) -> String): WireMap = wireOf(
            "colors" to wireOf("light" to colorsLight?.toWire(), "dark" to colorsDark?.toWire()),
            "shapes" to shapes?.toWire(),
            "font" to typography?.toWire(fontFamily),
            "labels" to labels?.wire,
            "container" to container?.toWire(),
            "input" to input?.toWire(fontFamily),
            "fields" to wireOf(*fields.map { (type, styles) -> type.wire to styles.toWire(fontFamily) }.toTypedArray()),
        )
    }

    /** Describes the colors of the fields. */
    data class Colors(
        /** A primary color used throughout the fields. */
        @ColorInt val primary: Int? = null,
        /** The color used for the background of the fields. */
        @ColorInt val component: Int? = null,
        /** The color used for the borders of the fields. */
        @ColorInt val componentBorder: Int? = null,
        /** The color of the text typed into the fields. */
        @ColorInt val onComponent: Int? = null,
        /** The color used for placeholder text. */
        @ColorInt val placeholderText: Int? = null,
        /** A color used to indicate errors. */
        @ColorInt val error: Int? = null,
    ) {
        internal fun toWire(): WireMap = wireOf(
            "primary" to primary?.let(::cssColor),
            "componentBackground" to component?.let(::cssColor),
            "componentBorder" to componentBorder?.let(::cssColor),
            "componentText" to onComponent?.let(::cssColor),
            "placeholderText" to placeholderText?.let(::cssColor),
            "error" to error?.let(::cssColor),
        )
    }

    /** Describes the shape of the fields. */
    data class Shapes(
        /** The corner radius of the fields. */
        val cornerRadiusDp: Float? = null,
        /** The height of the fields (in dp). */
        val inputHeight: Float? = null,
    ) {
        internal fun toWire(): WireMap = wireOf("borderRadius" to cornerRadiusDp, "inputHeight" to inputHeight)
    }

    /** Describes the typography used for text in the fields. */
    data class Typography(
        /** The font used in text. This should be a resource ID value. */
        @FontRes val fontResId: Int? = null,
    ) {
        internal fun toWire(fontFamily: (Int) -> String): WireMap = wireOf("family" to fontResId?.let(fontFamily))
    }

    enum class Status { INITIALIZING, READY, TOKENIZING, ERROR }

    /** The fields can take input and [tokenize] can run. */
    var onReady: (() -> Unit)? = null
    var onChange: ((CardFormState) -> Unit)? = null

    /**
     * The form cannot work, or one of its fields could not be shown. A failed field is named by
     * [CardFormError.elementType], and the form keeps running without it.
     */
    var onError: ((CardFormError) -> Unit)? = null

    /** The latest card-free snapshot, or null before the first field has reported. */
    var state: CardFormState? = null
        private set

    val isReady: Boolean get() = phase is Phase.Ready

    val status: Status
        get() = when (phase) {
            Phase.Opening -> Status.INITIALIZING
            Phase.Ready -> if (tokenizeCallback == null) Status.READY else Status.TOKENIZING
            is Phase.Failed -> Status.ERROR
        }

    internal val runtime = PaymentMethodsRuntime.get(activity.application)

    /** The root tag of the form's surface, which its fields carry. Null once the form has ended. */
    internal val formTag: Int? get() = surface?.rootTag

    private sealed interface Phase {
        data object Opening : Phase
        data object Ready : Phase
        data class Failed(val message: String) : Phase
    }

    private var phase: Phase = Phase.Opening

    /** What a field of this form starts from when its own option is null. */
    internal val unstyled: Boolean? = configuration.unstyled

    /** The form root's props. A tokenize is requested by naming a new attempt in them. */
    private val launchOptions: Bundle
    private var tokenizeSequence = 0
    private var tokenizeCallback: ((TokenizeResult) -> Unit)? = null
    private var surface: HeadlessSurface?

    /** Receives this form's events from the bundle. */
    private val events = PaymentMethodsEventTarget(::onEvent)

    init {
        runtime.follow(activity)

        /* The form's appearance wins over the session's. */
        val fontFamily = activity::reactFontFamily
        val appearance = sessionConfiguration.appearance?.toWire(fontFamily).orEmpty()
            .overlaid(configuration.appearance?.toWire(fontFamily).orEmpty())
        val props = wireOf(
            "type" to PaymentMethodsProtocol.FORM_TYPE,
            "protocolVersion" to PaymentMethodsProtocol.VERSION,
            "vaultDetails" to sessionConfiguration.vaultDetails.toWire(),
            "appearance" to appearance,
            "locale" to sessionConfiguration.locale,
            "readyTimeoutMs" to configuration.readyTimeoutMs,
        ).toBundle().apply {
            putBundle("hyper", hyperswitchConfiguration.toBundle())
        }
        launchOptions = Bundle().apply { putBundle("props", props) }

        /* A root that never joins a window. Stopping it is what ends the form in the bundle. */
        surface = HeadlessSurface.start(
            activity.applicationContext,
            runtime.reactHost,
            launchOptions,
            owner = events,
            moduleName = PaymentMethodsProtocol.FORM_COMPONENT,
        )
        /* SurfaceOwners holds owners weakly, so the running surface keeps the target alive. */
        surface?.hold(events)

        closeWith(activity)
    }

    // Fields

    /**
     * Makes [fields] part of this form; until then they show nothing. A field of another form
     * leaves it and starts again, empty, in this one. A form takes one field of each type.
     */
    fun bind(vararg fields: CardFieldView) = onMain {
        if (surface == null) return@onMain
        fields.forEach { it.bindTo(this) }
    }

    // Tokenize

    /**
     * Sends the card to the vault and returns its token. Never throws: a failure is a
     * [TokenizeResult.Failure]. [providerData] is passed to the vault's tokenize call and must hold
     * only JSON values. One tokenize runs at a time; a second fails with `tokenize_in_progress`.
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
        if (tokenizeCallback != null) {
            callback(TokenizeResult.Failure(TokenizeError.local("tokenize_in_progress", "This form is already tokenizing.")))
            return@onMain
        }
        val provider = try {
            providerData?.let(::providerDataOf)
        } catch (error: IllegalArgumentException) {
            callback(TokenizeResult.Failure(TokenizeError.local("invalid_provider_data", "providerData: ${error.message}")))
            return@onMain
        }
        tokenizeCallback = callback
        tokenizeSequence += 1
        /* Asked before the form is ready, it waits for it in the bundle, up to `readyTimeoutMs`. */
        launchOptions.getBundle("props")?.putBundle("tokenize", wireOf("attempt" to tokenizeSequence).toBundle().apply {
            provider?.let { putBundle("providerData", it.toBundle()) }
        })
        surface?.updateProps(launchOptions)
    }

    private fun resolveTokenize(result: TokenizeResult) {
        val callback = tokenizeCallback ?: return
        tokenizeCallback = null
        callback(result)
    }

    /** Ends the form and clears the card. Its fields go blank. Safe to call more than once. */
    fun close() = onMain { end("The card form was closed.") }

    /** Ends the form: stops its root and answers a pending tokenize with [message]. */
    private fun end(message: String) {
        val surface = surface ?: return
        this.surface = null
        surface.stop()
        phase = Phase.Failed(message)
        resolveTokenize(TokenizeResult.Failure(TokenizeError.local("form_unavailable", message)))
    }

    private fun onEvent(name: String, payload: Map<String, Any?>) {
        when (name) {
            PaymentMethodsProtocol.FORM_READY -> {
                if (phase !is Phase.Opening) return
                phase = Phase.Ready
                onReady?.invoke()
            }

            PaymentMethodsProtocol.FORM_CHANGE -> {
                val next = CardFormState.from(payload)
                if (next == state) return
                state = next
                onChange?.invoke(next)
            }

            /* The bundle has no form for this root any more, so the root is stopped. */
            PaymentMethodsProtocol.FORM_ERROR -> {
                val message = payload["message"] as? String ?: "The card form could not be shown."
                end(message)
                onError?.invoke(CardFormError(message))
            }

            /* A result for another attempt is not this tokenize's. */
            PaymentMethodsProtocol.TOKENIZE_RESULT -> {
                if ((payload["attempt"] as? Number)?.toInt() != tokenizeSequence) return
                resolveTokenize(tokenizeResultOf(payload["result"] as? Map<*, *> ?: emptyMap<String, Any?>()))
            }
        }
    }

    /** Closes the form with its Activity, and keeps it alive until then. */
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
}
