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
import kotlin.math.ceil

/**
 * One field of a [CardForm]. Get one from the form and place it like any other view, or declare
 * it in a layout with `app:elementType` and join it to a form with [CardForm.bind]. What is typed
 * into it cannot be read back; [state] says whether it is complete and valid.
 */
class CardFieldView : FrameLayout {

    val elementType: CardElementType

    /** Kept so the form, and with it the card, lasts while any of its fields is in use. Null until bound. */
    private var form: CardForm? = null

    /** The options the field runs with: its own, laid over its form's defaults. */
    private var options: CardFieldOptions

    internal constructor(
        context: Context,
        form: CardForm,
        elementType: CardElementType,
        options: CardFieldOptions,
        start: Boolean = true,
    ) : super(context) {
        this.elementType = elementType
        this.options = options
        this.form = form
        if (start) start(form)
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

    /** The height the field's content reported (PM_LAYOUT), in pixels; 0 before it has. */
    private var contentHeight = 0

    /** The bundle has drawn this field, so it can take an update. */
    private var drawn = false

    /** An [update] made after the field started but before it was drawn, sent once it is. */
    private var updateWaiting = false

    /** Joins [form], once. False when it already belongs to it. */
    internal fun bindTo(form: CardForm, defaults: CardFieldOptions): Boolean {
        val current = this.form
        if (current === form) return false
        check(current == null) { "This CardFieldView already belongs to another CardForm." }
        this.form = form
        options = options.over(defaults)
        start(form)
        return true
    }

    private fun start(form: CardForm) {
        /* A saved card stays out of the screen's first props, which React Native prints in
           development builds. It follows as an update once the field is drawn, as one chosen later would. */
        val props = options.copy(savedCard = null).toWire().toBundle().apply {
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
        /* Held by this view under the SDK's own key (the default tag is the app's): SurfaceOwners keeps it
           weakly, and nothing reads `events` again, so R8 removes the field in release builds. */
        setTag(R.id.hs_event_target, events)
        surface.attachView(view)
        surface.attach(form.runtime.reactHost)
        surface.start()
        this.surface = surface
        if (options.savedCard != null) updateWaiting = true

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
        /*
         * The surface view sizes itself from the content mounted when it is measured. Content that
         * mounts after that pass would leave the field 0 high, so it is held to the height the
         * content reported, as iOS does. A height the app set exactly still wins.
         */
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

    /* Commands go to the form by field type, so a field that has gone blank (its form closed, or
       another field of its type replaced it) sends none: it would reach the field that took its place. */
    fun focus() { if (surface != null) form?.send("focus", elementType) }

    fun blur() { if (surface != null) form?.send("blur", elementType) }

    fun clear() { if (surface != null) form?.send("clear", elementType) }

    /**
     * Changes the field's options. An option set in [options] replaces the field's; one left null
     * keeps it, so an option cannot be taken away once set (a [SavedCard] included): make a new
     * field for that. Give a CVC field its [SavedCard] this way when the card is chosen after the
     * field is on screen.
     */
    fun update(options: CardFieldOptions) {
        if (!UiThreadUtil.isOnUiThread()) {
            UiThreadUtil.runOnUiThread { update(options) }
            return
        }
        this.options = options.over(this.options)
        /* Not started yet: it starts with these options. */
        val form = form ?: return
        if (surface == null) return
        if (drawn) form.sendUpdate(elementType, this.options) else updateWaiting = true
    }

    /** The field has been on screen, so leaving it means the app moved on from it (see [CardForm.fieldShown]). */
    internal var wasShown = false
        private set

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        wasShown = true
        if (surface != null) form?.fieldShown(this)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (surface != null) form?.fieldHidden(this)
    }

    /** Ends this field's screen. The form calls it when the form closes, or when another field of its type replaces it. */
    internal fun stop() {
        val surface = surface ?: return
        this.surface = null
        setTag(R.id.hs_event_target, null)
        (getChildAt(0))?.let { SurfaceOwners.attach(it, null) }
        surface.stop()
        surface.detach()
        removeAllViews()
        /* A stopped field shows nothing, so it takes no room, in every measure pass. */
        contentHeight = 0
        measuredContentHeight = 0
        requestLayout()
    }

    private fun onEvent(name: String, payload: Map<String, Any?>) {
        when (name) {
            PaymentMethodsProtocol.FIELD_READY -> {
                drawn = true
                if (updateWaiting) {
                    updateWaiting = false
                    form?.sendUpdate(elementType, options)
                }
                onReady?.invoke()
            }

            PaymentMethodsProtocol.FIELD_CHANGE -> {
                val next = CardFieldState.from(payload) ?: return
                if (next == state) return
                state = next
                onChange?.invoke(next)
            }

            PaymentMethodsProtocol.FIELD_FOCUS -> onFocus?.invoke()

            PaymentMethodsProtocol.FIELD_BLUR -> onBlur?.invoke()

            /* The content's own height, in dp. Re-measuring the surface view picks up content
               that mounted after the last layout pass. */
            PaymentMethodsProtocol.FIELD_LAYOUT -> {
                val height = (payload["height"] as? Number)?.toFloat() ?: return
                val pixels = ceil(height * resources.displayMetrics.density).toInt()
                if (pixels == contentHeight) return
                contentHeight = pixels
                getChildAt(0)?.requestLayout()
            }

            /* The bundle could not show this field: its root shows nothing, so the field takes no
               room, and the form's onError says why. The form keeps running. */
            PaymentMethodsProtocol.FIELD_ERROR -> {
                contentHeight = 0
                measuredContentHeight = 0
                requestLayout()
                val message = payload["message"] as? String ?: "The card field could not be shown."
                form?.onError?.invoke(CardFormError(message, elementType))
            }
        }
    }
}
