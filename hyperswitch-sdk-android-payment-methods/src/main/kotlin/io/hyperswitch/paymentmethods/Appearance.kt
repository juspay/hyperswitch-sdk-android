package io.hyperswitch.paymentmethods

import android.graphics.Typeface
import androidx.annotation.ColorInt

/**
 * How the fields look. Mirrors the web SDK's `variables` and `labels`, with [container] and
 * [input] in place of the web's CSS rules.
 *
 * Precedence, lowest first: the session's appearance, the [CardForm.Configuration]'s appearance,
 * [fields] for the field's type, then the field's own [CardFieldOptions.styles].
 */
data class Appearance(
    val variables: Variables? = null,
    /** The default label behaviour of every field. */
    val labels: CardFieldOptions.LabelBehavior? = null,
    /** Every field's outer view. */
    val container: ContainerStyle? = null,
    /** Every field's text. */
    val input: InputStyle? = null,
    /** Per-field overrides, keyed by type. */
    val fields: Map<CardElementType, FieldStyles> = emptyMap(),
) {

    /** Theme values shared by every field. Colors are color ints; lengths are in dp. */
    data class Variables(
        @ColorInt val colorPrimary: Int? = null,
        @ColorInt val colorText: Int? = null,
        @ColorInt val colorDanger: Int? = null,
        @ColorInt val colorTextPlaceholder: Int? = null,
        @ColorInt val colorBackground: Int? = null,
        @ColorInt val borderColor: Int? = null,
        val borderRadius: Float? = null,
        val fontFamily: Typeface? = null,
        val inputFieldHeight: Float? = null,
    ) {
        internal fun over(base: Variables?): Variables = if (base == null) this else Variables(
            colorPrimary = colorPrimary ?: base.colorPrimary,
            colorText = colorText ?: base.colorText,
            colorDanger = colorDanger ?: base.colorDanger,
            colorTextPlaceholder = colorTextPlaceholder ?: base.colorTextPlaceholder,
            colorBackground = colorBackground ?: base.colorBackground,
            borderColor = borderColor ?: base.borderColor,
            borderRadius = borderRadius ?: base.borderRadius,
            fontFamily = fontFamily ?: base.fontFamily,
            inputFieldHeight = inputFieldHeight ?: base.inputFieldHeight,
        )
    }

    /** This appearance with [base] beneath it: a value set here wins, one left unset comes from [base]. */
    internal fun over(base: Appearance?): Appearance = if (base == null) this else Appearance(
        variables = variables?.over(base.variables) ?: base.variables,
        labels = labels ?: base.labels,
        container = container.over(base.container),
        input = input.over(base.input),
        fields = (base.fields.keys + fields.keys).associateWith { type ->
            fields[type].over(base.fields[type]) ?: FieldStyles()
        },
    )

    /** The bundle's `Appearance` (core/types.ts): colors, shapes and font, then the style slots. */
    internal fun toWire(): WireMap {
        val v = variables
        val colors = v?.let {
            wireOf(
                "primary" to it.colorPrimary?.let(::cssColor),
                "componentText" to it.colorText?.let(::cssColor),
                "error" to it.colorDanger?.let(::cssColor),
                "placeholderText" to it.colorTextPlaceholder?.let(::cssColor),
                "componentBackground" to it.colorBackground?.let(::cssColor),
                "componentBorder" to it.borderColor?.let(::cssColor),
            )
        }.orEmpty()
        val shapes = wireOf("borderRadius" to v?.borderRadius, "inputHeight" to v?.inputFieldHeight)
        val font = wireOf("family" to v?.fontFamily?.let(Fonts::nameOf))
        val fieldStyles = fields.mapKeys { it.key.wire }.mapValues { it.value.toWire() }.filterValues { it.isNotEmpty() }
        return wireOf(
            /* One set of colors: the bundle uses `light` when the scheme it is drawing has none of its own. */
            "colors" to colors.takeIf { it.isNotEmpty() }?.let { mapOf("light" to it) },
            "shapes" to shapes.takeIf { it.isNotEmpty() },
            "font" to font.takeIf { it.isNotEmpty() },
            "labels" to labels?.wire,
            "container" to container?.toWire()?.takeIf { it.isNotEmpty() },
            "input" to input?.toWire()?.takeIf { it.isNotEmpty() },
            "fields" to fieldStyles.takeIf { it.isNotEmpty() },
        )
    }
}

/** A field's outer view. Lengths are in dp. */
data class ContainerStyle(
    @ColorInt val backgroundColor: Int? = null,
    @ColorInt val borderColor: Int? = null,
    val borderWidth: Float? = null,
    val borderRadius: Float? = null,
) {
    internal fun toWire(): WireMap = wireOf(
        "backgroundColor" to backgroundColor?.let(::cssColor),
        "borderColor" to borderColor?.let(::cssColor),
        "borderWidth" to borderWidth,
        "borderRadius" to borderRadius,
    )
}

/** A field's text. [textSize] is in sp. */
data class InputStyle(
    @ColorInt val textColor: Int? = null,
    val textSize: Float? = null,
    val typeface: Typeface? = null,
) {
    internal fun toWire(): WireMap = wireOf(
        "color" to textColor?.let(::cssColor),
        "fontSize" to textSize,
        "fontFamily" to typeface?.let(Fonts::nameOf),
    )
}

/** A field's own [container] and [input] styles. */
data class FieldStyles(
    val container: ContainerStyle? = null,
    val input: InputStyle? = null,
) {
    internal fun toWire(): WireMap = wireOf(
        "container" to container?.toWire()?.takeIf { it.isNotEmpty() },
        "input" to input?.toWire()?.takeIf { it.isNotEmpty() },
    )
}

internal fun ContainerStyle?.over(base: ContainerStyle?): ContainerStyle? = when {
    this == null -> base
    base == null -> this
    else -> ContainerStyle(
        backgroundColor = backgroundColor ?: base.backgroundColor,
        borderColor = borderColor ?: base.borderColor,
        borderWidth = borderWidth ?: base.borderWidth,
        borderRadius = borderRadius ?: base.borderRadius,
    )
}

internal fun InputStyle?.over(base: InputStyle?): InputStyle? = when {
    this == null -> base
    base == null -> this
    else -> InputStyle(
        textColor = textColor ?: base.textColor,
        textSize = textSize ?: base.textSize,
        typeface = typeface ?: base.typeface,
    )
}

internal fun FieldStyles?.over(base: FieldStyles?): FieldStyles? = when {
    this == null -> base
    base == null -> this
    else -> FieldStyles(container = container.over(base.container), input = input.over(base.input))
}
