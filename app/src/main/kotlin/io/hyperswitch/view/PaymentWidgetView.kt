package io.hyperswitch.view

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.ReadableMap
import io.hyperswitch.BuildConfig
import com.facebook.react.bridge.UiThreadUtil
import io.hyperswitch.EventType
import io.hyperswitch.PaymentEvent
import io.hyperswitch.PaymentEventListener
import io.hyperswitch.model.HyperswitchBaseConfiguration
import io.hyperswitch.model.PaymentSessionConfiguration
import io.hyperswitch.paymentsession.LaunchOptions
import io.hyperswitch.paymentsheet.PaymentRequestData
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.paymentsheet.PaymentSheet
import io.hyperswitch.react.HyperFragment
import io.hyperswitch.react.ReactNativeController
import io.hyperswitch.react.PaymentExitPayload
import io.hyperswitch.react.ResultHandler

import kotlin.math.abs

/**
 * Sealed interface representing the configuration source for the payment widget.
 * Supports both native Android (PaymentSheet.Configuration) and React Native (ReadableMap) paths.
 */
sealed interface PaymentWidgetConfig {
    data class Native(val configuration: PaymentSheet.Configuration) : PaymentWidgetConfig
    data class ReactNative(val configuration: ReadableMap) : PaymentWidgetConfig
}

/**
 * Functional interface for listening to payment results.
 * Unified interface used by both native and React Native callers.
 */
fun interface PaymentResultListener {
    fun onPaymentResult(result: PaymentResult)
}

internal object ElementEvents {
    const val READY = "ready"
    const val FOCUS = "focus"
    const val BLUR = "blur"
}

fun interface ConfirmPaymentClickListener {
    fun onConfirmPaymentCallback(data: String, onConfirmPaymentCallback: (Boolean) -> Unit)
}


class PaymentWidgetView : FrameLayout {
    private var widgetConfig: PaymentWidgetConfig? = null
    private lateinit var launchOptions: LaunchOptions
    private var fragment: HyperFragment? = null
    private lateinit var mContext: Context
    private var sdkAuthorization: String = ""
    private var hsConfig: HyperswitchBaseConfiguration? = null

    private var resultHandler: ResultHandler? = null

    /** Identity of the session this widget belongs to (its prefetch root tag); null when unbound. */
    private var sessionTag: Int? = null

    fun setSessionTag(tag: Int?) {
        this.sessionTag = tag
    }

    private var confirmPaymentClickListener: ConfirmPaymentClickListener? = null

    private var changeListener: PaymentEventListener? = null
    private var readyListener: Runnable? = null
    private var focusListener: Runnable? = null
    private var blurListener: Runnable? = null

    /* `ready` can arrive before onReady is set (a CVC widget renders on attach, before bind);
       remembered so a later onReady still runs. UI thread only. */
    private var readyFired = false

    // One fragment listener for the widget's lifetime; handlers are read when each event arrives.
    private val eventDispatcher: (String, Map<String, Any?>) -> Unit = { name, payload ->
        when (name) {
            ElementEvents.READY -> {
                readyFired = true
                readyListener?.run()
            }
            ElementEvents.FOCUS -> focusListener?.run()
            ElementEvents.BLUR -> blurListener?.run()
            else -> {
                EventType.fromValue(name)?.let { type ->
                    PaymentEvent.fromMap(type, payload)?.let { event ->
                        changeListener?.onPaymentEvent(event)
                    }
                }
            }
        }
    }
    private var activeLayoutChangeListener: View.OnLayoutChangeListener? = null
    private var widgetShown = false

    constructor(context: Context) : super(context) {
        init(context)
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        init(context)
    }

    constructor(
        context: Context, attrs: AttributeSet?, defStyleAttr: Int
    ) : super(context, attrs, defStyleAttr) {
        init(context)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Session-bound widgets wait for their authorization; a CVC widget has none and shows at once.
        if (canShow()) {
            post { showWidgetInternal() }
        }
    }

    private fun init(context: Context) {
        if (id == NO_ID) {
            id = generateViewId()
        }
        this.mContext = context
        launchOptions = LaunchOptions(context.applicationContext, BuildConfig.VERSION_NAME, hsConfig)
    }

    fun setFragment(fragment: HyperFragment) {
        this.fragment = fragment
    }

    fun getFragment(): HyperFragment? {
        return this.fragment
    }

    private var widgetType: String? = null

    private val fragmentTag: String
        get() = "HyperPaymentSheet_${this.id}"

    /** The CVC widget is stateless: no session, no credentials until confirm hands them over. */
    private val requiresSession: Boolean
        get() = widgetType != CVC_WIDGET_TYPE

    private fun canShow(): Boolean = !requiresSession || !isSdkAuthorizationEmpty()

    fun initWidget(config: HyperswitchBaseConfiguration) {
        this.hsConfig = config
        this.widgetType = this.widgetType ?: DEFAULT_WIDGET_TYPE
        launchOptions = LaunchOptions(mContext.applicationContext, BuildConfig.VERSION_NAME, config)
        ReactNativeController.initialize(mContext.applicationContext as Application)
    }

    fun isSdkAuthorizationEmpty(): Boolean {
        return this.sdkAuthorization.isEmpty()
    }

    fun setWidgetType(widgetType: String?) {
        this.widgetType = widgetType
    }


    /** Native path - sets configuration using PaymentSheet.Configuration */
    fun setConfiguration(configuration: PaymentSheet.Configuration) {
        widgetConfig = PaymentWidgetConfig.Native(configuration)
        pushConfigurationToLiveWidget()
    }

    /** RN bridge path - sets configuration using ReadableMap */
    fun setConfiguration(configuration: ReadableMap) {
        widgetConfig = PaymentWidgetConfig.ReactNative(configuration)
        pushConfigurationToLiveWidget()
    }

    // A CVC widget renders before bind, so a configuration set later must reach the live root.
    private fun pushConfigurationToLiveWidget() {
        val fragment = this.fragment ?: return
        fragment.updateConfiguration(getLaunchOptions().getBundle("props")?.getBundle("configuration"))
    }

    /** Resolves the configuration to a Map<String, Any>? regardless of source */
    private fun resolveConfiguration(): Bundle? {
        return when (val c = widgetConfig) {
            is PaymentWidgetConfig.Native -> {
                c.configuration.bundle
            }

            is PaymentWidgetConfig.ReactNative -> {
                val configMap =
                    io.hyperswitch.utils.ConversionUtils.readableMapToMap(c.configuration as com.facebook.react.bridge.ReadableMap)
                this.launchOptions.toBundle(configMap)
            }

            null -> null
        }
    }

    /** Native / coroutine path - caller passes a PaymentResultListener */
    fun onPaymentResult(listener: PaymentResultListener) {
        resultHandler = ResultHandler.typed(listener::onPaymentResult)
    }

    /** Pass-through path: a handler that can take the bundle's raw result. */
    internal fun onPaymentResult(handler: ResultHandler) {
        resultHandler = handler
    }

    /** RN bridge path - converts PaymentResult to ReadableMap before invoking Callback */
    fun onPaymentResult(callback: Callback) {
        resultHandler = ResultHandler.typed { result ->
            val args = Arguments.createMap()
            when (result) {
                is PaymentResult.Completed -> {
                    args.putString("status", "completed")
                    args.putString("data", result.data)
                }

                is PaymentResult.Failed -> {
                    args.putString("status", "failed")
                    args.putString("message", result.throwable.message)
                    args.putString("code", "")
                }

                is PaymentResult.Canceled -> {
                    args.putString("status", "cancelled")
                    args.putString("data", result.data)
                }
            }
            callback.invoke(args)
        }
    }

    private fun dispatchResult(payload: PaymentExitPayload) {
        resultHandler?.invoke(payload)
    }

    fun onPaymentConfirmButtonClick(
        callback: (
            data: PaymentRequestData?,
            onConfirmPaymentCallback: (Boolean) -> Unit
        ) -> Unit
    ) {
        confirmPaymentClickListener = ConfirmPaymentClickListener { data, onConfirmPaymentCallback ->
            callback(PaymentRequestData.parse(data), onConfirmPaymentCallback)
        }
    }

    fun onPaymentConfirmButtonClickWithMap(
        callback: (
            data: Map<String, Any?>,
            onConfirmPaymentCallback: (Boolean) -> Unit
        ) -> Unit
    ) {
        confirmPaymentClickListener = ConfirmPaymentClickListener { data, onConfirmPaymentCallback ->
            callback(PaymentRequestData.toMap(data), onConfirmPaymentCallback)
        }
    }

    fun onPaymentConfirmButtonClick(listener: ConfirmPaymentClickListener) {
        confirmPaymentClickListener = listener
    }

    private fun dispatchConfirmTriggered(
        data: String,
        onConfirmPaymentCallback: (Boolean) -> Unit
    ) {
        if(confirmPaymentClickListener == null){
            onConfirmPaymentCallback(true)
        }else {
            confirmPaymentClickListener?.onConfirmPaymentCallback(data, onConfirmPaymentCallback)
        }
    }

    fun onChange(listener: PaymentEventListener) {
        this.changeListener = listener
    }

    fun onReady(listener: Runnable) = onUiThread {
        this.readyListener = listener
        if (readyFired) listener.run()
    }

    private fun onUiThread(block: () -> Unit) {
        if (UiThreadUtil.isOnUiThread()) block() else UiThreadUtil.runOnUiThread(block)
    }

    fun onFocus(listener: Runnable) {
        this.focusListener = listener
    }

    fun onBlur(listener: Runnable) {
        this.blurListener = listener
    }

    fun getLaunchOptions(): Bundle {
        val bundle = this.launchOptions.getBundle(
            configuration = resolveConfiguration(),
            type = widgetType ?: DEFAULT_WIDGET_TYPE,
            from = when (widgetConfig) {
                is PaymentWidgetConfig.Native -> "nativeWidget"
                is PaymentWidgetConfig.ReactNative -> "rn"
                null -> "nativeWidget"
            },
            sessionConfig = if (this.sdkAuthorization.isNotEmpty()) PaymentSessionConfiguration(this.sdkAuthorization) else null,
        )
        sessionTag?.let { tag ->
            bundle.getBundle("props")?.getBundle("sdkParams")?.putInt("sessionTag", tag)
        }
        return bundle
    }

    fun confirmPayment(callback: (PaymentResult) -> Unit) = confirmPayment(ResultHandler.typed(callback))

    internal fun confirmPayment(callback: ResultHandler) {
        val fragment = this.fragment ?: return callback(noRoot())
        val sessionConfig = sdkAuthorization.takeIf { requiresSession && it.isNotEmpty() }
            ?.let { PaymentSessionConfiguration(it).toBundle() }
        fragment.confirmPayment(sessionConfig, callback)
    }


    fun confirmCvcPayment(
        sdkAuthorization: String,
        paymentToken: String,
        billing: String?,
        callback: (PaymentResult) -> Unit
    ) = confirmCvcPayment(sdkAuthorization, paymentToken, billing, ResultHandler.typed(callback))

    internal fun confirmCvcPayment(
        sdkAuthorization: String,
        paymentToken: String,
        billing: String?,
        callback: ResultHandler
    ) {
        val fragment = this.fragment ?: return callback(noRoot())
        fragment.confirmCvcPayment(sdkAuthorization, paymentToken, billing, callback)
    }

    /**
     * An id for the fragment container. The FragmentManager finds a container by id in the whole
     * window, and React Native gives its views their React tags as ids: small integers, as
     * [View.generateViewId] hands out too. A container sharing an id with a React view gets the
     * fragment attached inside that view, and the widget's own area stays empty. So the generated
     * id is moved to the top of its range, which React tags do not reach in practice.
     */
    private fun containerId(window: View?): Int {
        var id: Int
        do {
            id = 0x00F00000 or (View.generateViewId() and 0x000FFFFF)
        } while (window?.findViewById<View>(id) != null)
        return id
    }

    private fun noRoot(): PaymentResult = PaymentResult.Failed(
        Throwable("The widget has no React root").apply { initCause(Throwable("WIDGET_UNAVAILABLE")) }
    )

    fun setSdkAuthorization(sdkAuthorization: String) {
        this.sdkAuthorization = sdkAuthorization
        // Auto-show widget if already attached to window.
        // Use post() to guarantee execution on the main thread — callers may
        // invoke this from a background thread (e.g. Java integration).
        if (isAttachedToWindow && canShow()) {
            post { showWidgetInternal() }
        }
    }

    fun showWidgetInternal() {
        if (!canShow()) return  // callers already guard; no need to retry
        if (widgetShown) return
        widgetShown = true
        val activity = context as? FragmentActivity ?: return

        if (activity.isFinishing || activity.isDestroyed) return

        // A widget created outside a session (CVC) is the first thing to touch the SDK.
        ReactNativeController.initialize(activity.application)

        val tag = fragmentTag
        val fragment = HyperFragment.Builder().setComponentName("hyperSwitch")
            .setLaunchOptions(this.getLaunchOptions()).setTransient(true).build()
        this.setFragment(fragment)

        // The fragment is this view's own; the FragmentManager already tracks it by tag.
        val frameLayout = FrameLayout(activity).apply {
            id = containerId(activity.window?.decorView)
            layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }
        this.addView(frameLayout, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val containerWidth = this.width
        val containerHeight = this.height
        frameLayout.post {
            frameLayout.measure(
                View.MeasureSpec.makeMeasureSpec(containerWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(containerHeight, View.MeasureSpec.EXACTLY)
            )
            frameLayout.layout(0, 0, frameLayout.measuredWidth, frameLayout.measuredHeight)
            setupLayout(frameLayout, containerWidth, containerHeight)
            if (activity.isFinishing || activity.isDestroyed || !frameLayout.isAttachedToWindow) {
                widgetShown = false
                return@post
            }
            try {
                activity.supportFragmentManager.beginTransaction()
                    .replace(frameLayout.id, fragment as Fragment, tag)
                    .commitNowAllowingStateLoss()
            } catch (e: Exception) {
                widgetShown = false
                return@post
            }

            frameLayout.post { fragment.view?.requestLayout() }
        }
        this.fragment?.setOnPaymentResult(ResultHandler(::dispatchResult))
        this.fragment?.setOnPaymentConfirmButtonClick(::dispatchConfirmTriggered)
        this.fragment?.setOnEventCallback(eventDispatcher)
        this.fragment?.setOnExit {
            removeWidget()
        }
    }

    private fun setupLayout(view: View, width: Int, height: Int) {
        // Do an initial one-shot layout pass.
        manuallyLayoutChildren(view, width, height)

        // Re-layout only when the view's dimensions actually change, not every frame.
        // This prevents the continuous forced layout() calls that destabilise focus
        // in the embedded React Native TextInput (e.g. CVCWidget).
        val listener = View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val newW = right - left
            val newH = bottom - top
            val oldW = oldRight - oldLeft
            val oldH = oldBottom - oldTop
            if (newW != oldW || newH != oldH) {
                manuallyLayoutChildren(v, newW, newH)
            }
        }
        view.addOnLayoutChangeListener(listener)
        activeLayoutChangeListener = listener
    }

    fun stopLayout() {
        activeLayoutChangeListener?.let { listener ->
            // We don't hold a reference to the view here, so we rely on removeWidget()
            // calling removeAllViews() which detaches the listener automatically.
            // Nulling the reference is sufficient to prevent leaks.
            activeLayoutChangeListener = null
        }
    }

    fun removeWidget() {
        try {
            this.cancelPendingInputEvents()
            stopLayout()
            val activity = context as? FragmentActivity ?: return
            val manager = activity.supportFragmentManager
            manager.findFragmentByTag(fragmentTag)?.let { fragment ->
                if (fragment.isAdded && !manager.isDestroyed) {
                    manager.beginTransaction().remove(fragment).commitNowAllowingStateLoss()
                }
            }
            this.fragment = null
            readyFired = false
            post {
                removeAllViews()
            }
            widgetShown = false
        } catch (_: Exception) {
            // Handle the errors
        }
    }

    private fun manuallyLayoutChildren(view: View, width: Int, height: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
    }

    private var startY = 0f
    private var startX = 0f

    /**
     * Never intercept touch events - let the fragment's ReactRootView handle them.
     * This prevents the parent RN ScrollView from stealing touches before the
     * inner ReactFragment's ReactRootView gets a chance to process them.
     */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return false
    }

    /**
     * Dispatch touch events and coordinate with parent ScrollView.
     * For vertical scrolling, we request the parent to not intercept touches,
     * allowing the inner ReactScrollView (inside the fragment) to handle them.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                startY = ev.y
                startX = ev.x
                // Do not disallow parent interception on DOWN — this was originally written
                // for a parent RN ScrollView, but in native embedding (e.g. WidgetActivity)
                // it prevents the outer Android ScrollView from ever scrolling.
                // Direction-based gating on MOVE below is sufficient.
            }

            MotionEvent.ACTION_MOVE -> {
                val dy = abs(ev.y - startY)
                val dx = abs(ev.x - startX)
                parent?.requestDisallowInterceptTouchEvent(dy > dx)
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private companion object {
        const val DEFAULT_WIDGET_TYPE = "widgetPaymentSheet"
        const val CVC_WIDGET_TYPE = "cvcWidget"
    }
}
