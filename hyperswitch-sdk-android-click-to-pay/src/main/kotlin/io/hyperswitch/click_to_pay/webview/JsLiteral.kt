package io.hyperswitch.click_to_pay.webview

import android.text.TextUtils
import io.hyperswitch.webview.utils.HSWebViewUtils
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal fun js(value: String?): String = if (value == null) "null" else JSONObject.quote(value)

internal fun htmlAttr(value: String): String = TextUtils.htmlEncode(value)

internal fun httpsUrlOrNull(value: String?): String? = value?.takeIf { HSWebViewUtils.validateHttpsUrl(it) }

internal fun jsJson(raw: String?): String {
    if (raw == null) return "null"
    return try {
        val tokener = JSONTokener(raw)
        val value = tokener.nextValue()
        if (tokener.nextClean() != 0.toChar()) return js(raw)
        when (value) {
            is JSONObject, is JSONArray -> value.toString()
            is Number, is Boolean -> value.toString()
            JSONObject.NULL -> "null"
            else -> js(value.toString())
        }
    } catch (e: JSONException) {
        js(raw)
    }
}
