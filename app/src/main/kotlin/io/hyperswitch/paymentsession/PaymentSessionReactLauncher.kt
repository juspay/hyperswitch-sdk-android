package io.hyperswitch.paymentsession

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.addCallback
import androidx.fragment.app.FragmentActivity
import com.facebook.react.bridge.Arguments
import com.facebook.react.common.assets.ReactFontManager
import com.facebook.react.modules.core.DefaultHardwareBackBtnHandler
import com.facebook.react.uimanager.PixelUtil
import io.hyperswitch.BuildConfig
import io.hyperswitch.PaymentEventListener
import io.hyperswitch.paymentsheet.PaymentMessageActions
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.paymentsheet.PaymentSheet
import io.hyperswitch.react.HyperActivity
import io.hyperswitch.react.HyperFragment
import io.hyperswitch.react.HyperReactRuntime
import io.hyperswitch.react.ReactNativeController
import io.hyperswitch.react.ResultHandler
import io.hyperswitch.react.UpdateIntentReplyTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * One PaymentSession's surfaces on the shared React host. The session owns a
 * prefetch surface, whose root tag is the session's identity in JS, and at most
 * one saved-payment-methods surface. Replies from either come back by root tag.
 */
class PaymentSessionReactLauncher(
    private val activity: Activity,
    private val hsConfig: HyperswitchBaseConfiguration? = null,
) : SDKInterface, UpdateIntentReplyTarget {

    override var sessionConfig: PaymentSessionConfiguration? = null

    /** The running prefetch surface and the props it currently renders. */
    private class Prefetch(val surface: HeadlessSurface, val props: Bundle)

    /** Written on the main thread; read from any thread through [sessionTag]. */
    @Volatile
    private var prefetch: Prefetch? = null
    private val prefetchSurface: HeadlessSurface?
        get() = prefetch?.surface

    /** Set by [close]: no surface is started again for this session. */
    @Volatile
    private var closed = false

    /** Numbers updateIntent calls so the surface can tell consecutive ones apart. */
    private var updateIntentSequence = 0
    private var savedPaymentMethods: Pair<HeadlessSurface, HeadlessAttempt>? = null
    private var walletLaunch: WalletLaunch? = null
    private val launchOptions = LaunchOptions(activity, BuildConfig.VERSION_NAME, hsConfig)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val runtime: HyperReactRuntime
        get() = ReactNativeController.runtime

    /** Root tag of the prefetch surface: the session's identity in JS. Null until prefetched. */
    override val sessionTag: Int?
        get() = prefetchSurface?.rootTag

    /**
     * One updateIntent in flight. JS replies name their [sequence], so a reply to an earlier
     * attempt never decides this one; identity-checked on finish as well.
     */
    private class UpdateIntentAttempt(
        val sequence: Int,
        val authorizationProvider: (onAuthorization: (String) -> Unit) -> Unit,
        val onResult: (Result<String>) -> Unit,
    ) {
        /** JS let the update start: the merchant has been asked for the new authorization. */
        var started = false
        var authorization: String? = null
    }

    @Volatile
    private var updateIntentAttempt: UpdateIntentAttempt? = null

    /** True between `updateIntent` being called and its result; confirms are refused meanwhile. */
    val isUpdatingIntent: Boolean
        get() = updateIntentAttempt != null

    override fun initializeReactNativeInstance() {
        try {
            // Allows merchants to use their own Application class without extending MainApplication.
            ReactNativeController.initialize(activity.application)
            // The host runs this session's JS only while its Activity is resumed.
            runtime.follow(activity)
        } catch (ex: IllegalStateException) {
            throw IllegalStateException(
                "HyperSDK not initialized. Please call HyperSDK.initialize() in your Application.onCreate()",
                ex
            )
        } catch (ex: RuntimeException) {
            throw IllegalStateException(
                "Failed to initialize React Native instance. " + "Please check your AndroidManifest.xml and React Native configuration.",
                ex
            )
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    // ── Prefetch surface ──────────────────────────────────────────────────────

    /**
     * Main thread. Starts the prefetch surface once, under the current [sessionConfig]. Its
     * root tag is the session's identity for every other surface, so it is never replaced:
     * changed credentials reach it through its props. Null before [initPaymentSession] and
     * after [close].
     */
    private fun ensurePrefetch(): HeadlessSurface? {
        prefetch?.let { return it.surface }
        if (closed) return null
        val config = sessionConfig ?: return null
        val props = bottomInsetToDIPFromPixel(
            launchOptions.getBundle(activity.applicationContext, config, null, emptyList())
        )
        // getBundle hardcodes type=payment.
        props.getBundle("props")?.putString("type", "prefetch")
        return HeadlessSurface.start(activity.applicationContext, runtime.reactHost, props, owner = this)
            .also { prefetch = Prefetch(it, props) }
    }

    /**
     * Starts the prefetch surface, or moves a running one to the current [sessionConfig]:
     * React re-renders it under the new credentials and JS fetches for them.
     */
    override fun prefetch() {
        runOnMain {
            val current = prefetch
            if (current == null) {
                ensurePrefetch()
                return@runOnMain
            }
            val config = sessionConfig ?: return@runOnMain
            failPendingUpdateIntent("SESSION_REINITIALISED", "initPaymentSession replaced the intent while updateIntent was in flight")
            updateIntentSequence += 1
            pushUpdateIntent("complete", config)
            savedPaymentMethods?.second?.sdkAuthorization = config.sdkAuthorization
        }
    }

    /** Resolves once the prefetch surface is running, which is when its data is on its way. */
    override suspend fun awaitReady() {
        val surface = withContext(Dispatchers.Main.immediate) { ensurePrefetch() } ?: return
        surface.awaitStarted()
    }

    // ── Update intent ─────────────────────────────────────────────────────────

    /**
     * Drives the prefetch surface through its props, not events: `init` asks the session's JS
     * whether the update may start, which it may not while a payment of one of the session's
     * surfaces is under way. Only once JS lets it start (overlay on the session's other
     * surfaces) is the merchant asked for the new authorization; then `complete` carries the new
     * credentials and the surface refetches and fans out in JS. There is no timer: the attempt
     * ends with a JS reply, or with the native event that rules a reply out (the session closed
     * or re-initialised). Config commits on success.
     */
    override fun updateIntent(
        authorizationProvider: (onAuthorization: (String) -> Unit) -> Unit,
        onResult: (Result<String>) -> Unit
    ) {
        mainHandler.post {
            if (updateIntentAttempt != null) {
                onResult(Result.failure(failure("ALREADY_IN_PROGRESS", "updateIntent already in progress")))
                return@post
            }
            if (ensurePrefetch() == null) {
                val (code, message) =
                    if (closed) "SESSION_CLOSED" to "The payment session was closed"
                    else "NOT_INITIALISED" to "initPaymentSession has not been called"
                onResult(Result.failure(failure(code, message)))
                return@post
            }
            updateIntentSequence += 1
            updateIntentAttempt = UpdateIntentAttempt(updateIntentSequence, authorizationProvider, onResult)
            pushUpdateIntent("init", configuration = null)
        }
    }

    /** JS let [attempt] start: ask the merchant for the new authorization. */
    private fun start(attempt: UpdateIntentAttempt) {
        attempt.started = true
        attempt.authorizationProvider { auth ->
            mainHandler.post { refetch(auth, attempt) }
        }
    }

    private fun refetch(auth: String, attempt: UpdateIntentAttempt) {
        if (updateIntentAttempt !== attempt) return
        if (auth.isEmpty()) {
            // The overlay went up on `init`; JS lowers it on `cancel`.
            pushUpdateIntent("cancel", configuration = null)
            finish(attempt, Result.failure(failure("INVALID_SDK_AUTHORIZATION", "No sdkAuthorization was provided")))
            return
        }
        if (prefetch == null) {
            finish(attempt, Result.failure(failure("SESSION_CLOSED", "The payment session was closed")))
            return
        }
        attempt.authorization = auth

        pushUpdateIntent("complete", PaymentSessionConfiguration(auth))
    }

    /**
     * Main thread. Re-renders the prefetch root with an `updateIntent` marker and, for
     * `complete`, the new `paymentSessionConfig`. The surface then carries the attempted
     * credentials whatever the outcome, as JS switched to them; [sessionConfig] only commits
     * on success.
     *
     * Mutating the retained bundle is safe: React never keeps a reference to it. The surface
     * constructor and [HeadlessSurface.updateProps] both deep-copy it into a NativeMap
     * (`Arguments.fromBundle`) synchronously on the calling thread, and every caller of this
     * function runs on the main thread, so nothing reads the bundle in between.
     */
    private fun pushUpdateIntent(phase: String, configuration: PaymentSessionConfiguration?) {
        val current = prefetch ?: return
        val inner = current.props.getBundle("props") ?: return
        configuration?.let { inner.putBundle("paymentSessionConfig", it.toBundle()) }
        inner.putBundle("updateIntent", Bundle().apply {
            putInt("attempt", updateIntentSequence)
            putString("phase", phase)
        })
        current.surface.updateProps(current.props)
    }

    /** JS reply, routed here because this launcher owns the prefetch surface it came from. */
    override fun onUpdateIntentReply(eventType: String, resultJson: String) {
        mainHandler.post { handleUpdateIntentReply(eventType, resultJson) }
    }

    private fun handleUpdateIntentReply(type: String, resultJson: String) {
        val attempt = updateIntentAttempt ?: return
        val answered = runCatching { JSONObject(resultJson).optInt("attempt", -1) }.getOrDefault(-1)
        // A reply names its attempt. The crash fallback's names none, and ends the one in flight.
        if (answered != -1 && answered != attempt.sequence) return
        when (type) {
            "UPDATE_INTENT_INIT_RETURNED" -> {
                if (attempt.started) return
                val verdict = parseUpdateIntentResult(resultJson, "")
                // Refused (a payment is under way): JS raised no overlay, so there is none to lower.
                if (verdict.isFailure) finish(attempt, verdict) else start(attempt)
            }
            "UPDATE_INTENT_COMPLETE_RETURNED" -> {
                val auth = attempt.authorization ?: ""
                val result = parseUpdateIntentResult(resultJson, auth)
                if (result.isSuccess) {
                    sessionConfig = PaymentSessionConfiguration(auth)
                    savedPaymentMethods?.second?.sdkAuthorization = auth
                }
                finish(attempt, result)
            }
        }
    }

    private fun finish(attempt: UpdateIntentAttempt, result: Result<String>) {
        if (updateIntentAttempt !== attempt) return
        updateIntentAttempt = null
        attempt.onResult(result)
    }

    /**
     * Ends the attempt in flight once native knows its JS reply can no longer arrive, and
     * tells the surface so the session's other surfaces lower their overlay.
     */
    private fun failPendingUpdateIntent(code: String, message: String) {
        updateIntentAttempt?.let {
            pushUpdateIntent("cancel", configuration = null)
            finish(it, Result.failure(failure(code, message)))
        }
    }

    private fun parseUpdateIntentResult(json: String, auth: String): Result<String> = try {
        val obj = JSONObject(json)
        when (val status = obj.optString("status")) {
            "failed", "error", "cancelled" -> Result.failure(
                failure(
                    obj.optString("code").ifEmpty { "UNKNOWN_ERROR" },
                    obj.optString("message").ifEmpty { status },
                )
            )
            else -> Result.success(auth)
        }
    } catch (e: Exception) {
        Result.failure(failure("UNKNOWN_ERROR", "Invalid update intent result"))
    }

    private fun failure(code: String, message: String): Throwable =
        Throwable(message).apply { initCause(Throwable(code)) }

    // ── Saved payment methods ─────────────────────────────────────────────────

    /**
     * Starts a HyperHeadless surface in saved-payment-methods mode. Its owner is a
     * [HeadlessAttempt] that delivers the handler and routes confirms; a new call
     * replaces the previous surface and fails whatever it still had pending.
     */
    override fun startSavedPaymentMethods(
        configuration: SavedPaymentMethodsConfiguration?,
        onHandler: (PaymentSessionHandler) -> Unit,
    ) {
        runOnMain {
            if (closed) {
                val reason = "The payment session was closed"
                val failure = Arguments.createMap().apply {
                    putString("code", "SESSION_CLOSED")
                    putString("message", reason)
                }
                val refused = HeadlessAttempt("", onHandler).apply {
                    refuseConfirms(PaymentResult.Failed(Throwable(reason).apply { initCause(Throwable("SESSION_CLOSED")) }))
                }
                onHandler(PaymentSessionHandlerImpl(refused, failure, failure, Arguments.createArray()))
                return@runOnMain
            }
            val bundle = launchOptions.getBundle(
                activity.applicationContext,
                sessionConfig,
                null,
                emptyList(),
            )
            bundle.getBundle("props")?.apply {
                // getBundle hardcodes type=payment.
                putString("type", "headless")
                configuration?.let { putBundle("configuration", it.bundle) }
            }
            stampSessionTag(bundle)
            val attempt = HeadlessAttempt(
                sessionConfig?.sdkAuthorization ?: "",
                onHandler,
                updating = { updateIntentAttempt != null },
                redirectHost = activity,
            )
            savedPaymentMethods?.let { (surface, previous) ->
                previous.cancel()
                surface.stop()
            }
            savedPaymentMethods = HeadlessSurface.start(
                activity.applicationContext, runtime.reactHost, bundle, attempt
            ) to attempt
        }
    }

    // ── Google Pay widget ─────────────────────────────────────────────────────

    /** Whether this device can pay with Google Pay at all; [callback] runs once, on the main thread. */
    fun canMakePayment(callback: (Boolean) -> Unit) {
        runOnMain { GooglePayReadiness.check(activity.applicationContext, hsConfig?.publishableKey, callback) }
    }

    /**
     * Whether Google Pay can pay for this session's payment: its payment methods list enables
     * Google Pay and the backend returned a Google Pay session for it. [callback] runs on the main
     * thread once that data has loaded; false once the session is closed.
     */
    fun isGooglePaySupported(callback: (Boolean) -> Unit) {
        runOnMain {
            if (closed) return@runOnMain callback(false)
            val check = WalletSupportCheck(callback)
            check.start(startWalletSurface(check, confirm = false))
        }
    }

    /**
     * Pays for this session's payment with Google Pay. [resultHandler] runs once, on the main
     * thread. A launch on a device that cannot pay with Google Pay, or while another launch or an
     * intent update is in progress, fails at once.
     */
    fun launchGooglePay(resultHandler: (PaymentResult) -> Unit) = launchGooglePay(ResultHandler.typed(resultHandler))

    /** Pass-through [launchGooglePay]: the bundle's raw result JSON out. */
    internal fun launchGooglePayRaw(resultHandler: (String) -> Unit) = launchGooglePay(ResultHandler.raw(resultHandler))

    private fun launchGooglePay(resultHandler: ResultHandler) {
        runOnMain {
            if (closed) {
                return@runOnMain resultHandler(PaymentResult.Failed(failure("SESSION_CLOSED", "The payment session was closed")))
            }
            GooglePayReadiness.check(activity.applicationContext, hsConfig?.publishableKey) { canPay ->
                if (!canPay) {
                    return@check resultHandler(
                        PaymentResult.Failed(failure("GOOGLE_PAY_UNAVAILABLE", "This device cannot pay with Google Pay"))
                    )
                }
                // Read after the check, which may outlast the session.
                if (closed) {
                    return@check resultHandler(PaymentResult.Failed(failure("SESSION_CLOSED", "The payment session was closed")))
                }
                if (updateIntentAttempt != null) {
                    // The confirm would pay the intent that is being replaced.
                    return@check resultHandler(
                        PaymentResult.Failed(failure("UPDATE_IN_PROGRESS", "An intent update is in progress; launch after it completes"))
                    )
                }
                if (walletLaunch != null) {
                    return@check resultHandler(
                        PaymentResult.Failed(failure("ALREADY_IN_PROGRESS", "A Google Pay payment is already in progress for this session"))
                    )
                }
                val launch = WalletLaunch(activity, ResultHandler { payload ->
                    walletLaunch = null
                    resultHandler(payload)
                })
                walletLaunch = launch
                launch.start(startWalletSurface(launch, confirm = true))
            }
        }
    }

    /**
     * Main thread. Starts a wallet-widget surface for one call, on the session's current payment.
     * With [confirm], its first props ask for the payment.
     */
    private fun startWalletSurface(owner: Any, confirm: Boolean): HeadlessSurface {
        val props = launchOptions.getBundle(activity.applicationContext, sessionConfig, null, emptyList())
        props.getBundle("props")?.apply {
            // getBundle hardcodes type=payment.
            putString("type", "walletWidget")
            if (confirm) putBundle("widgetConfirm", Bundle().apply { putInt("attempt", 1) })
        }
        stampSessionTag(props)
        return HeadlessSurface.start(activity.applicationContext, runtime.reactHost, props, owner)
    }

    // ── Sheet ─────────────────────────────────────────────────────────────────

    override fun presentSheet(
        sessionConfig: PaymentSessionConfiguration?,
        configuration: PaymentSheet.Configuration?
    ): Boolean = presentSheet(sessionConfig, configuration, emptyList(), null, null)

    override fun presentSheet(configurationMap: Map<String, Any?>): Boolean =
        presentSheet(configurationMap, emptyList(), null, null)

    override fun presentSheet(
        sessionConfig: PaymentSessionConfiguration?,
        configuration: PaymentSheet.Configuration?,
        subscribedEvents: List<String>,
        eventListener: PaymentEventListener?,
        onResult: ((PaymentResult) -> Unit)?,
    ): Boolean {
        val bundle = launchOptions.getBundle(sessionConfig, configuration, subscribedEvents)
        applyFonts(configuration, bundle)
        return presentSheet(bottomInsetToDIPFromPixel(bundle), eventListener, onResult?.let { ResultHandler.typed(it) }) { method, type, index, text ->
            PaymentMessageActions.run(configuration, method, type, index, text)
        }
    }

    override fun presentSheet(
        configurationMap: Map<String, Any?>,
        subscribedEvents: List<String>,
        eventListener: PaymentEventListener?,
        onResult: ((PaymentResult) -> Unit)?,
    ): Boolean = presentSheetFromMap(configurationMap, subscribedEvents, eventListener, onResult?.let { ResultHandler.typed(it) })

    /** Pass-through both ways: a raw configuration map in, and the bundle's raw result JSON out. */
    internal fun presentSheetRaw(
        configurationMap: Map<String, Any?>,
        subscribedEvents: List<String>,
        eventListener: PaymentEventListener?,
        onResult: (String) -> Unit,
    ): Boolean = presentSheetFromMap(configurationMap, subscribedEvents, eventListener, ResultHandler.raw(onResult))

    private fun presentSheetFromMap(
        configurationMap: Map<String, Any?>,
        subscribedEvents: List<String>,
        eventListener: PaymentEventListener?,
        onResult: ResultHandler?,
    ): Boolean {
        val bundle = launchOptions.getBundleWithHyperParams(configurationMap, subscribedEvents)
        return presentSheet(bottomInsetToDIPFromPixel(bundle), eventListener, onResult)
    }

    private fun presentSheet(
        bundle: Bundle,
        eventListener: PaymentEventListener?,
        onResult: ResultHandler?,
        messageAction: MessageActionHandler? = null,
    ): Boolean {
        // A transaction on a destroyed Activity's FragmentManager is dropped without a word, and
        // the completion with it.
        val refusal = when {
            activity.isFinishing || activity.isDestroyed -> "ACTIVITY_UNAVAILABLE" to "The session's Activity is no longer running"
            closed -> "SESSION_CLOSED" to "The payment session was closed"
            else -> null
        }
        if (refusal != null) {
            onResult?.invoke(PaymentResult.Failed(failure(refusal.first, refusal.second)))
            return false
        }
        stampSessionTag(bundle)
        if (activity is DefaultHardwareBackBtnHandler && activity is FragmentActivity) {
            // The fragment owns this presentation: its root view carries it, so the JS exit
            // call for this sheet's root tag lands on it and nowhere else.
            val fragment = HyperFragment.Builder()
                .setComponentName("hyperSwitch")
                .setLaunchOptions(bundle)
                .setFabricEnabled(true)
                .setTransient(true)
                .build()
            onResult?.let { fragment.setOnPaymentResult(it) }
            eventListener?.let { fragment.setOnEventCallback(it) }
            messageAction?.let { fragment.setOnMessageAction(it) }

            // Scoped to the fragment, so the callback leaves with it.
            activity.onBackPressedDispatcher.addCallback(fragment) {
                fragment.onBackPressed()
            }

            activity.supportFragmentManager.beginTransaction()
                .add(android.R.id.content, fragment, "paymentSheet")
                .commitAllowingStateLoss()

            return true
        } else {
            // An Intent cannot carry the completion; HyperActivity resolves through the
            // one-shot manager instead of an owner, which hands on the parsed result only.
            onResult?.let { handler -> PaymentSheetCallbackManager.setCallback({ handler(it) }, false) }
            PaymentSheetCallbackManager.messageAction = messageAction
            activity.startActivity(
                Intent(
                    activity.applicationContext,
                    HyperActivity::class.java
                ).apply {
                    putExtra("flow", 1)
                    putExtra("configuration", bundle)
                })

            return false
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    /** Stops every surface this session started and fails what is still waiting on them. */
    override fun close() {
        runOnMain {
            closed = true
            failPendingUpdateIntent("SESSION_CLOSED", "The payment session was closed")
            savedPaymentMethods?.let { (surface, attempt) ->
                attempt.cancel()
                surface.stop()
            }
            savedPaymentMethods = null
            walletLaunch?.stop("SESSION_CLOSED", "The payment session was closed")
            walletLaunch = null
            prefetchSurface?.stop()
            prefetch = null
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Surfaces of this session carry its tag so JS scopes session-wide events to it. */
    private fun stampSessionTag(bundle: Bundle) {
        val tag = prefetchSurface?.rootTag ?: return
        bundle.getBundle("props")?.getBundle("sdkParams")?.putInt("sessionTag", tag)
    }

    private fun applyFonts(configuration: PaymentSheet.Configuration?, bundle: Bundle) {
        configuration?.appearance?.typography?.fontResId?.let {
            ReactFontManager.getInstance().addCustomFont(
                activity,
                activity.resources.getResourceName(it).toString().split("/")[1],
                it
            )
            bundle.getBundle("props")?.getBundle("configuration")?.getBundle("appearance")
                ?.getBundle("font")?.let { font ->
                    font.remove("fontResId")
                    font.putString(
                        "family",
                        activity.resources.getResourceName(it).toString().split("/")[1]
                    )
                }
        }

        configuration?.appearance?.primaryButton?.typography?.fontResId?.let {
            ReactFontManager.getInstance().addCustomFont(
                activity,
                activity.resources.getResourceName(it).toString().split("/")[1],
                it
            )
            bundle.getBundle("props")?.getBundle("configuration")?.getBundle("appearance")
                ?.getBundle("primaryButton")?.getBundle("typography")?.let { typography ->
                    typography.remove("fontResId")
                    typography.putString(
                        "family",
                        activity.resources.getResourceName(it).toString().split("/")[1]
                    )
                }
        }
    }

    private fun bottomInsetToDIPFromPixel(bundle: Bundle): Bundle {
        val propsBundle = bundle.getBundle("props")
        val sdkParamsBundle = propsBundle?.getBundle("sdkParams")
        sdkParamsBundle?.getFloat("topInset")?.let { dipValue ->
            sdkParamsBundle.putFloat("topInset", PixelUtil.toDIPFromPixel(dipValue))
        }
        sdkParamsBundle?.getFloat("leftInset")?.let { dipValue ->
            sdkParamsBundle.putFloat("leftInset", PixelUtil.toDIPFromPixel(dipValue))
        }
        sdkParamsBundle?.getFloat("rightInset")?.let { dipValue ->
            sdkParamsBundle.putFloat("rightInset", PixelUtil.toDIPFromPixel(dipValue))
        }
        sdkParamsBundle?.getFloat("bottomInset")?.let { dipValue ->
            sdkParamsBundle.putFloat("bottomInset", PixelUtil.toDIPFromPixel(dipValue))
        }
        return bundle
    }

    private companion object {
        const val TAG = "PaymentSessionReactLauncher"
    }
}
