package io.hyperswitch.paymentmethods

import android.content.Context
import android.os.Bundle
import androidx.annotation.FontRes
import com.facebook.react.common.assets.ReactFontManager

/*
 * The values this SDK sends to the Payment Methods bundle: plain maps in the names the bundle
 * reads, turned into a Bundle for a root's props.
 */

internal typealias WireMap = Map<String, Any>

/** Leaves out null values, empty maps and the numbers JSON cannot carry (NaN, Infinity). */
internal fun wireOf(vararg entries: Pair<String, Any?>): WireMap =
    buildMap { entries.forEach { (key, value) -> if (value != null && value.isSet()) put(key, value) } }

private fun Any.isSet(): Boolean = when (this) {
    is Double -> isFinite()
    is Float -> isFinite()
    is Map<*, *> -> isNotEmpty()
    else -> true
}

/** This map with [other] laid over it: nested maps merge key by key, any other value replaces. */
internal fun WireMap.overlaid(other: WireMap): WireMap = buildMap {
    putAll(this@overlaid)
    other.forEach { (key, value) ->
        val current = this[key]
        @Suppress("UNCHECKED_CAST")
        put(key, if (current is Map<*, *> && value is Map<*, *>) (current as WireMap).overlaid(value as WireMap) else value)
    }
}

/** As a root's props carry it. */
internal fun Map<String, Any?>.toBundle(): Bundle = Bundle().also { bundle ->
    forEach { (key, value) ->
        when (value) {
            null -> bundle.putString(key, null)
            is String -> bundle.putString(key, value)
            is Boolean -> bundle.putBoolean(key, value)
            is Int -> bundle.putInt(key, value)
            is Number -> bundle.putDouble(key, value.toDouble())
            is Map<*, *> -> @Suppress("UNCHECKED_CAST") bundle.putBundle(key, (value as Map<String, Any?>).toBundle())
            is List<*> -> bundle.putSerializable(key, value.toBundleList())
            else -> error("A wire value is a string, boolean, number, map or list: $key")
        }
    }
}

/** A list's maps as Bundles, as React Native reads them. */
private fun List<*>.toBundleList(): ArrayList<Any?> = mapTo(ArrayList()) { item ->
    when (item) {
        is Map<*, *> -> @Suppress("UNCHECKED_CAST") (item as Map<String, Any?>).toBundle()
        is List<*> -> item.toBundleList()
        else -> item
    }
}

/** Tokenize's provider data, passed on as-is. A value JSON cannot hold is refused. */
internal fun providerDataOf(data: Map<String, Any?>): Map<String, Any?> =
    data.mapValues { (_, value) -> jsonValueOf(value) }

private fun jsonValueOf(value: Any?): Any? = when (value) {
    null -> null
    is Map<*, *> -> value.entries.associate { (key, item) -> key.toString() to jsonValueOf(item) }
    is Iterable<*> -> value.map(::jsonValueOf)
    is Array<*> -> value.map(::jsonValueOf)
    is Double -> value.also { require(it.isFinite()) { "$it is not a JSON number" } }
    is Float -> value.also { require(it.isFinite()) { "$it is not a JSON number" } }
    is String, is Boolean, is Number -> value
    else -> throw IllegalArgumentException("${value::class.java.simpleName} is not a JSON value")
}

/** A color int as an `rgba()` string: `#RRGGBBAA` would be read in CSS order, which is not Android's. */
internal fun cssColor(color: Int): String {
    val alpha = ((color ushr 24) and 0xFF) / 255.0
    val red = (color shr 16) and 0xFF
    val green = (color shr 8) and 0xFF
    val blue = color and 0xFF
    return "rgba($red, $green, $blue, ${"%.3f".format(java.util.Locale.ROOT, alpha)})"
}

/** Registers a font resource with React Native under the resource's own name, and returns that name. */
internal fun Context.reactFontFamily(@FontRes fontResId: Int): String =
    resources.getResourceEntryName(fontResId).also {
        ReactFontManager.getInstance().addCustomFont(this, it, fontResId)
    }
