package io.hyperswitch.paymentmethods

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.facebook.react.bridge.UiThreadUtil
import com.facebook.react.runtime.ReactSurfaceImpl
import com.facebook.react.runtime.ReactSurfaceView
import io.hyperswitch.paymentmethods.react.PaymentMethodsEventTarget
import io.hyperswitch.paymentmethods.react.PaymentMethodsProtocol
import io.hyperswitch.react.SurfaceOwners
import io.hyperswitch.reactnative.R as ReactNativeR
import kotlin.math.ceil

/**
 * One field of a [CardForm]. Declare it in a layout with `app:elementType`, or make one in code,
 * and make it part of a form with [CardForm.bind]. What is typed into it cannot be read back;
 * [state] says whether it is complete and valid. The field runs only while it is in a window.
 */
class CardFieldView : FrameLayout {

    val elementType: CardElementType

    /** The field's form, which the field keeps alive. Null until bound. */
    private var form: CardForm? = null

    /** The field's own options, as props. One left out takes its form's. */
    private var options: WireMap

    /** In code. Shows nothing until [CardForm.bind] makes it part of a form. */
    @JvmOverloads
    constructor(
        context: Context,
        elementType: CardElementType,
        options: CardFieldOptions = CardFieldOptions(),
    ) : super(context) {
        this.elementType = elementType
        this.options = options.toWire(context::reactFontFamily)
    }

    /** From a layout. Shows nothing until [CardForm.bind] makes it part of a form. */
    @JvmOverloads
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int = 0) : super(context, attrs, defStyleAttr) {
        val read = context.obtainStyledAttributes(attrs, R.styleable.CardFieldView, defStyleAttr, 0)
        try {
            elementType = CardElementType.entries.getOrNull(read.getInt(R.styleable.CardFieldView_elementType, -1))
                ?: throw IllegalArgumentException(
                    "CardFieldView needs app:elementType: cardNumber, cardExpiry, cardCvc or cardholderName."
                )
            fun <T> choice(index: Int, values: List<T>): T? = values.getOrNull(read.getInt(index, -1))
            options = CardFieldOptions(
                placeholder = read.getString(R.styleable.CardFieldView_placeholder),
                label = read.getString(R.styleable.CardFieldView_label),
                labelBehavior = choice(R.styleable.CardFieldView_fieldLabelBehavior, CardFieldOptions.LabelBehavior.entries),
                errorDisplay = choice(R.styleable.CardFieldView_errorDisplay, CardFieldOptions.ErrorDisplay.entries),
                unstyled = if (read.hasValue(R.styleable.CardFieldView_unstyled)) {
                    read.getBoolean(R.styleable.CardFieldView_unstyled, false)
                } else {
                    null
                },
                cvcIcon = read.getString(R.styleable.CardFieldView_cvcIcon)?.let { text ->
                    CardFieldOptions.CvcIcon.entries.firstOrNull { it.wire == text }
                        ?: throw IllegalArgumentException("app:cvcIcon is \"default\" or \"hidden\", not \"$text\".")
                },
                cardBrandIcon = choice(R.styleable.CardFieldView_cardBrandIcon, CardFieldOptions.CardBrandIcon.entries),
            ).toWire(context::reactFontFamily)
        } finally {
            read.recycle()
        }
    }

    var onReady: (() -> Unit)? = null
    var onChange: ((CardFieldState) -> Unit)? = null
    var onFocus: (() -> Unit)? = null
    var onBlur: (() -> Unit)? = null

    /** The latest snapshot, or null before the field has reported. */
    var state: CardFieldState? = null
        private set

    /** The field root's props: its options and its last requests. */
    private val props = Bundle()
    private var requestSequence = 0
    private var surface: ReactSurfaceImpl? = null

    /** Receives this field's events from the bundle. */
    private val events = PaymentMethodsEventTarget(::onEvent)
    private var measuredContentHeight = 0

    /** The content's reported height in pixels; 0 before it reports. */
    private var contentHeight = 0

    /** Joins [form]. A field of another form leaves it and starts again, empty, in this one. */
    internal fun bindTo(form: CardForm) {
        if (this.form === form) return
        stop()
        this.form = form
        if (isAttachedToWindow) start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
    }

    /** Starts the field's root, once the field has a live form. */
    private fun start() {
        val form = form ?: return
        val formTag = form.formTag ?: return
        if (surface != null) return

        /* A new root starts from the options alone: earlier requests are not repeated. */
        props.clear()
        props.putAll(wireOf("unstyled" to form.unstyled).overlaid(options).toBundle())
        props.putString("type", PaymentMethodsProtocol.FIELD_TYPE)
        props.putInt("protocolVersion", PaymentMethodsProtocol.VERSION)
        props.putInt("formTag", formTag)
        props.putString("elementType", elementType.wire)

        val surface = ReactSurfaceImpl(
            context,
            PaymentMethodsProtocol.FIELD_COMPONENT,
            Bundle().apply { putBundle("props", props) },
        )
        val view = ReactSurfaceView(context, surface)
        SurfaceOwners.attach(view, events)
        /* SurfaceOwners holds owners weakly, so the view keeps the target alive under the SDK's own tag. */
        setTag(ReactNativeR.id.hs_event_target, events)
        surface.attachView(view)
        surface.attach(form.runtime.reactHost)
        surface.start()
        this.surface = surface

        /* The app sets the width; the content sets the height. */
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** Ends the field's root. */
    private fun stop() {
        val surface = surface ?: return
        this.surface = null
        setTag(ReactNativeR.id.hs_event_target, null)
        getChildAt(0)?.let { SurfaceOwners.attach(it, null) }
        surface.stop()
        surface.detach()
        removeAllViews()
        collapse()
    }

    /**
     * A parent may measure with no width at all (a weighted row does). Passed on, that would empty
     * the field for a moment and close the keyboard, so such a pass is answered from the last real one.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || width == 0) {
            setMeasuredDimension(width, maxOf(measuredContentHeight, contentHeight))
            return
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        /* Content that mounts after this pass would leave the field 0 high, so it is held to the
           height the content reported. A height the app set exactly still wins. */
        val surfaceView = getChildAt(0)
        if (surfaceView != null && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY &&
            measuredHeight < contentHeight
        ) {
            val height = resolveSize(contentHeight, heightMeasureSpec)
            surfaceView.measure(
                MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(measuredWidth, height)
        }
        measuredContentHeight = measuredHeight
    }

    fun focus() = request("focus")

    fun blur() = request("blur")

    fun clear() = request("clear")

    /**
     * Changes the field's options. An option set in [options] replaces the field's; one left null
     * keeps it.
     */
    fun update(options: CardFieldOptions) = onMain {
        this.options = this.options.overlaid(options.toWire(context::reactFontFamily))
        /* Not started yet: it starts with these options. */
        if (surface == null) return@onMain
        props.putAll(this.options.toBundle())
        push()
    }

    /** Asked before the field is drawn, it runs once it is. Requests run in the order asked. */
    private fun request(name: String) = onMain {
        requestSequence += 1
        props.putBundle(name, wireOf("attempt" to requestSequence).toBundle())
        push()
    }

    private fun push() {
        surface?.updateInitProps(Bundle().apply { putBundle("props", props) })
    }

    /** Takes no room: the field draws nothing. */
    private fun collapse() {
        contentHeight = 0
        measuredContentHeight = 0
        requestLayout()
    }

    private fun onEvent(name: String, payload: Map<String, Any?>) {
        when (name) {
            PaymentMethodsProtocol.FIELD_READY -> onReady?.invoke()

            PaymentMethodsProtocol.FIELD_CHANGE -> {
                val next = CardFieldState.from(payload) ?: return
                if (next == state) return
                state = next
                onChange?.invoke(next)
            }

            PaymentMethodsProtocol.FIELD_FOCUS -> onFocus?.invoke()

            PaymentMethodsProtocol.FIELD_BLUR -> onBlur?.invoke()

            /* The content's height in dp; zero once the field draws nothing. */
            PaymentMethodsProtocol.FIELD_LAYOUT -> {
                val height = (payload["height"] as? Number)?.toFloat() ?: return
                val pixels = ceil(height * resources.displayMetrics.density).toInt()
                if (pixels == contentHeight) return
                if (pixels == 0) {
                    collapse()
                } else {
                    contentHeight = pixels
                    getChildAt(0)?.requestLayout()
                }
            }

            /* Only this field failed: it takes no room and the form keeps running. */
            PaymentMethodsProtocol.FIELD_ERROR -> {
                collapse()
                val message = payload["message"] as? String ?: "The card field could not be shown."
                form?.onError?.invoke(CardFormError(message, elementType))
            }
        }
    }

    private fun onMain(block: () -> Unit) {
        if (UiThreadUtil.isOnUiThread()) block() else UiThreadUtil.runOnUiThread(block)
    }
}
