package io.hyperswitch.paymentmethods

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.facebook.react.runtime.ReactSurfaceImpl
import com.facebook.react.runtime.ReactSurfaceView
import io.hyperswitch.paymentmethods.react.PaymentMethodsEventTarget
import io.hyperswitch.paymentmethods.react.PaymentMethodsProtocol
import io.hyperswitch.react.SurfaceOwners
import io.hyperswitch.reactnative.R as ReactNativeR
import kotlin.math.ceil

/**
 * One field of a [CardForm]. Get one from the form and place it like any other view. What is
 * typed into it cannot be read back; [state] says whether it is complete and valid.
 */
class CardFieldView : FrameLayout {

    val elementType: CardElementType

    /** Kept so the form, and with it the card, lasts while any of its fields is in use. */
    private var form: CardForm? = null

    private val options: CardFieldOptions

    internal constructor(
        context: Context,
        form: CardForm,
        elementType: CardElementType,
        options: CardFieldOptions,
    ) : super(context) {
        this.elementType = elementType
        this.options = options
        this.form = form
        start(form)
    }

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
            )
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

    private var surface: ReactSurfaceImpl? = null

    /** What the bundle says about this field lands here. Held by the view, so it lasts as long. */
    private val events = PaymentMethodsEventTarget(::onEvent)
    private var measuredContentHeight = 0
    private var contentHeight = 0

    internal fun bindTo(form: CardForm): Boolean {
        val current = this.form
        if (current === form) return false
        check(current == null) { "This CardFieldView already belongs to another CardForm." }
        this.form = form
        start(form)
        return true
    }

    private fun start(form: CardForm) {
        val props = options.toBundle().apply {
            putString("type", PaymentMethodsProtocol.FIELD_TYPE)
            putInt("protocolVersion", PaymentMethodsProtocol.VERSION)
            putString("formId", form.formId)
            putString("elementType", elementType.wire)
        }

        val surface = ReactSurfaceImpl(
            context,
            PaymentMethodsProtocol.FIELD_COMPONENT,
            Bundle().apply { putBundle("props", props) },
        )
        val view = ReactSurfaceView(context, surface)
        SurfaceOwners.attach(view, events)
        setTag(ReactNativeR.id.hs_event_target, events)
        surface.attachView(view)
        surface.attach(form.runtime.reactHost)
        surface.start()
        this.surface = surface

        /* The width is the app's to decide and the height is the field's. */
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /**
     * A parent sizing itself may measure with no width at all: a weighted row does, to find a
     * baseline. Passed on, that would lay the field out empty for a moment, and Android takes
     * focus away from a view that becomes empty, so the keyboard would close as it opened.
     * Such a pass is answered from the last real one and never reaches React.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || width == 0) {
            setMeasuredDimension(width, maxOf(measuredContentHeight, contentHeight))
            return
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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

    fun focus() {
        form?.send("focus", elementType)
    }

    fun blur() {
        form?.send("blur", elementType)
    }

    fun clear() {
        form?.send("clear", elementType)
    }

    /** Ends this field's screen. The form calls it when the form closes. */
    internal fun stop() {
        val surface = surface ?: return
        this.surface = null
        form = null
        setTag(ReactNativeR.id.hs_event_target, null)
        (getChildAt(0))?.let { SurfaceOwners.attach(it, null) }
        surface.stop()
        surface.detach()
        removeAllViews()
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

            PaymentMethodsProtocol.FIELD_LAYOUT -> {
                val height = (payload["height"] as? Number)?.toFloat() ?: return
                val pixels = ceil(height * resources.displayMetrics.density).toInt()
                if (pixels == contentHeight) return
                contentHeight = pixels
                getChildAt(0)?.requestLayout()
            }
        }
    }
}
