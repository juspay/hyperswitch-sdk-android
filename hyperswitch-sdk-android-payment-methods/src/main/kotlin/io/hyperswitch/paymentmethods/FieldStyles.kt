package io.hyperswitch.paymentmethods

import androidx.annotation.ColorInt
import androidx.annotation.FontRes

/** Describes the styles of a card field. */
data class FieldStyles(
    /** The style of the field's outer view. */
    val container: ContainerStyle? = null,
    /** The style of the field's text. */
    val input: InputStyle? = null,
) {
    internal fun toWire(fontFamily: (Int) -> String): WireMap = wireOf(
        "container" to container?.toWire(),
        "input" to input?.toWire(fontFamily),
    )
}

/** Describes the outer view of a card field. Lengths are in dp. */
data class ContainerStyle(
    /** The background color of the field. */
    @ColorInt val backgroundColor: Int? = null,
    /** The border color of the field. */
    @ColorInt val borderColor: Int? = null,
    /** The border width of the field. */
    val borderWidth: Float? = null,
    /** The corner radius of the field. */
    val borderRadius: Float? = null,
) {
    internal fun toWire(): WireMap = wireOf(
        "backgroundColor" to backgroundColor?.let(::cssColor),
        "borderColor" to borderColor?.let(::cssColor),
        "borderWidth" to borderWidth,
        "borderRadius" to borderRadius,
    )
}

/** Describes the text of a card field. */
data class InputStyle(
    /** The color of the text typed into the field. */
    @ColorInt val textColor: Int? = null,
    /** The size of the text typed into the field (in sp). */
    val textSize: Float? = null,
    /** The font of the text typed into the field. This should be a resource ID value. */
    @FontRes val fontResId: Int? = null,
) {
    internal fun toWire(fontFamily: (Int) -> String): WireMap = wireOf(
        "color" to textColor?.let(::cssColor),
        "fontSize" to textSize,
        "fontFamily" to fontResId?.let(fontFamily),
    )
}
