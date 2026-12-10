package io.hyperswitch.paymentmethods

import android.graphics.Typeface
import android.os.Bundle
import com.facebook.react.common.assets.ReactFontManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap

/*
 * How this SDK's values reach the Payment Methods bundle. Everything is first a plain map of
 * strings, booleans, numbers and maps, in the names the bundle reads (`hosted/protocol.ts` in
 * hyperswitch-client-core). A screen's first props take it as a Bundle; a command takes it as
 * JSON text.
 */

internal typealias WireMap = Map<String, Any>

/**
 * Leaves out the keys whose value is null, so an unset option stays unset in the bundle, and the
 * numbers that are not finite (NaN, Infinity): JSON cannot carry them (`JSONObject.put` throws, and
 * an update would then throw on the main thread), so such a value counts as unset too.
 */
internal fun wireOf(vararg entries: Pair<String, Any?>): WireMap =
    buildMap { entries.forEach { (key, value) -> if (value != null && value.fitsJson()) put(key, value) } }

/** False for a number JSON cannot carry. Not named isFinite: that would hide Kotlin's own. */
private fun Any.fitsJson(): Boolean = when (this) {
    is Double -> isFinite()
    is Float -> isFinite()
    else -> true
}

internal fun WireMap.toBundle(): Bundle = Bundle().also { bundle ->
    forEach { (key, value) ->
        when (value) {
            is String -> bundle.putString(key, value)
            is Boolean -> bundle.putBoolean(key, value)
            is Int -> bundle.putInt(key, value)
            is Number -> bundle.putDouble(key, value.toDouble())
            is Map<*, *> -> @Suppress("UNCHECKED_CAST") bundle.putBundle(key, (value as WireMap).toBundle())
            else -> error("A wire value is a string, boolean, number or map: $key")
        }
    }
}

internal fun WireMap.toJson(): String = toJsonObject().toString()

private fun WireMap.toJsonObject(): JSONObject = JSONObject().also { json ->
    forEach { (key, value) ->
        @Suppress("UNCHECKED_CAST")
        json.put(key, if (value is Map<*, *>) (value as WireMap).toJsonObject() else value)
    }
}

/** For data the app hands over as-is (tokenize's provider data): maps, lists and plain values. */
internal fun jsonOf(value: Any?): Any? = when (value) {
    null -> JSONObject.NULL
    is Map<*, *> -> JSONObject().also { json -> value.forEach { (k, v) -> json.put(k.toString(), jsonOf(v)) } }
    is Iterable<*> -> JSONArray().also { json -> value.forEach { json.put(jsonOf(it)) } }
    is Array<*> -> JSONArray().also { json -> value.forEach { json.put(jsonOf(it)) } }
    is Double -> value.also { require(it.isFinite()) { "$it is not a JSON number" } }
    is Float -> value.also { require(it.isFinite()) { "$it is not a JSON number" } }
    is String, is Boolean, is Number -> value
    else -> throw IllegalArgumentException("${value::class.java.simpleName} is not a JSON value")
}

/**
 * A color int as React Native reads it. `#RRGGBBAA` would be read in CSS order, which is not
 * Android's, so the channels are spelled out.
 */
internal fun cssColor(color: Int): String {
    val alpha = ((color ushr 24) and 0xFF) / 255.0
    val red = (color shr 16) and 0xFF
    val green = (color shr 8) and 0xFF
    val blue = color and 0xFF
    return "rgba($red, $green, $blue, ${"%.3f".format(java.util.Locale.ROOT, alpha)})"
}

/**
 * A Typeface has no name React Native could look up, so each one the app passes is registered
 * with React Native's font manager under a name of this SDK's own, and the fields are given that
 * name. The same Typeface keeps its name for the life of the process.
 */
internal object Fonts {
    private val names = WeakHashMap<Typeface, String>()
    private var next = 0

    @Synchronized
    fun nameOf(typeface: Typeface): String = names.getOrPut(typeface) {
        "hyperswitch-pm-font-${next++}".also { ReactFontManager.getInstance().addCustomFont(it, typeface) }
    }
}
